package com.trackpro.video;
import com.trackpro.mettax.MettaMedia;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RecorderAudioTest {
    @Test void g711CompandingAndBothDownlinkPayloadTypesKeepStandardAudioFraming(){byte[] pcm=new byte[]{0,0,0x10,0x27,(byte)0xf0,(byte)0xd8};for(int codec:new int[]{6,7}){byte[] wire=RecorderAudio.downlink("999000123456",32,65535,1000,pcm,codec);var packet=MettaMedia.decode(wire);assertEquals(29,wire.length);assertEquals(codec,packet.payloadType());assertEquals(32,packet.channel());byte[] decoded=RecorderAudio.pcm(packet.body(),codec);for(int n=0;n<3;n++){short expected=(short)((pcm[n*2]&255)|(pcm[n*2+1]<<8)),actual=(short)((decoded[n*2]&255)|(decoded[n*2+1]<<8));assertTrue(Math.abs(expected-actual)<600,"G.711 sample differs beyond quantisation");}}}
    @Test void droppedOutOfOrderExpiredAndOversizedFragmentsCannotPolluteAudio(){var frames=new RecorderAudio.Frames();assertNull(frames.accept(packet(1,1,1000,new byte[]{1,2}),0));assertNull(frames.accept(packet(3,2,1000,new byte[]{3,4}),10));assertArrayEquals(new byte[]{5,6},frames.accept(packet(4,0,1200,new byte[]{5,6}),20));assertNull(frames.accept(packet(5,1,1400,new byte[]{7,8}),30));assertNull(frames.accept(packet(6,2,1400,new byte[]{9,10}),3000));assertThrows(IllegalArgumentException.class,()->frames.accept(packet(7,0,1600,new byte[8193]),4000));}
    private MettaMedia.Packet packet(int sequence,int fragment,long time,byte[] bytes){return new MettaMedia.Packet("999000123456",1,6,3,fragment,sequence,time,bytes);}
}
