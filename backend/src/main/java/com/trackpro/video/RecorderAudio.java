package com.trackpro.video;

import com.trackpro.mettax.MettaMedia;
import java.io.*;

/** Standard 26-byte JT1078 audio envelopes; fragmented input has bounded memory and lifetime. */
public final class RecorderAudio {
    private RecorderAudio(){}
    public static final class Frames {
        private ByteArrayOutputStream partial;private int sequence,codec;private long timestamp,started;
        public byte[] accept(MettaMedia.Packet packet,long now){
            if(packet.dataType()!=3||packet.body().length>8192)throw new IllegalArgumentException("Unsupported cabin audio frame");
            if(partial!=null&&now-started>2000)partial=null;
            if(packet.fragment()==0){partial=null;return packet.body();}
            if(packet.fragment()==1){partial=new ByteArrayOutputStream();partial.writeBytes(packet.body());sequence=(packet.sequence()+1)&65535;timestamp=packet.timestamp();codec=packet.payloadType();started=now;return null;}
            if(partial==null)return null;
            if(packet.sequence()!=sequence||packet.timestamp()!=timestamp||packet.payloadType()!=codec||partial.size()+packet.body().length>8192){partial=null;return null;}
            partial.writeBytes(packet.body());sequence=(sequence+1)&65535;if(packet.fragment()==3)return null;if(packet.fragment()!=2){partial=null;throw new IllegalArgumentException("Invalid audio fragment");}byte[] result=partial.toByteArray();partial=null;return result;
        }
    }
    public static byte[] pcm(byte[] input,int codec){
        if(input.length<1||input.length>8192||codec!=6&&codec!=7)throw new IllegalArgumentException("Audio needs G.711 A-law or mu-law");byte[] result=new byte[input.length*2];for(int n=0;n<input.length;n++){int value=input[n]&255,sample;
            if(codec==6){value^=0x55;int segment=(value&0x70)>>4;sample=(value&15)<<4;sample+=segment==0?8:0x108;if(segment>1)sample<<=segment-1;if((value&128)==0)sample=-sample;}
            else{value=(~value)&255;sample=(((value&15)<<3)+132)<<((value&0x70)>>4);sample-=132;if((value&128)!=0)sample=-sample;}
            result[n*2]=(byte)sample;result[n*2+1]=(byte)(sample>>8);
        }return result;
    }
    public static byte[] downlink(String terminal,int channel,int sequence,long timestamp,byte[] pcm,int codec){
        if(codec==6)return MettaMedia.audio(terminal,channel,sequence,timestamp,pcm);
        if(codec!=7||pcm.length<2||(pcm.length&1)!=0||pcm.length>1900)throw new IllegalArgumentException("Unsupported talkback codec or frame size");
        byte[] audio=new byte[pcm.length/2];for(int n=0;n<audio.length;n++){int sample=(short)((pcm[n*2]&255)|(pcm[n*2+1]<<8));int sign=sample<0?128:0;sample=Math.min(32635,Math.abs(sample))+132;int exponent=7;for(int mask=0x4000;exponent>0&&(sample&mask)==0;exponent--,mask>>=1){}audio[n]=(byte)~(sign|(exponent<<4)|((sample>>(exponent+3))&15));}
        return new com.trackpro.mettax.MettaCodec.Writer().u32(0x30316364).u8(0x81).u8(0x87).u16(sequence&65535).bytes(com.trackpro.mettax.MettaCodec.bcdDigits(terminal,6)).u8(channel).u8(0x30).u64(timestamp).u16(audio.length).bytes(audio).array();
    }
}
