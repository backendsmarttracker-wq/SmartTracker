package com.trackpro.video;

import com.trackpro.mettax.MettaMedia;
import java.io.ByteArrayOutputStream;
import java.util.*;

/** One instance per admitted logical channel. Never publish a partial or undecodable GOP. */
public final class RecorderFrames {
    public record Frame(byte[] annexB,long timestamp,boolean keyframe,String codec) {}
    private static final int MAX_FRAME=2_000_000;
    private ByteArrayOutputStream pending;
    private long pendingAt,pendingTimestamp;
    private int pendingType,nextSequence,lastSequence=-1;
    private byte[] sps,pps,vps;
    private String codec;
    private boolean ready;
    private long firstWall=-1,lastWall,lastDevice=-1,outputTime;

    public Frame accept(MettaMedia.Packet packet,long nowMillis) {
        if(packet.body().length==0||packet.body().length>MAX_FRAME||packet.timestamp()<0)
            throw new IllegalArgumentException("Invalid recorder video frame");
        int sequence=packet.sequence()&65535;
        if(lastSequence==sequence)return null;
        if(lastSequence>=0&&sequence!=((lastSequence+1)&65535)){pending=null;ready=false;}
        lastSequence=sequence;
        if(packet.dataType()>2)return null;
        if(pending!=null&&(nowMillis-pendingAt>2000||nowMillis<pendingAt)) {pending=null;ready=false;}
        byte[] body;
        switch(packet.fragment()) {
            case 0 -> {pending=null;body=packet.body();}
            case 1 -> {
                pending=new ByteArrayOutputStream();pending.writeBytes(packet.body());
                pendingAt=nowMillis;pendingTimestamp=packet.timestamp();pendingType=packet.dataType();
                nextSequence=(sequence+1)&65535;return null;
            }
            case 2,3 -> {
                if(pending==null)return null;
                if(sequence!=nextSequence||packet.timestamp()!=pendingTimestamp||packet.dataType()!=pendingType||pending.size()+packet.body().length>MAX_FRAME) {
                    pending=null;ready=false;return null;
                }
                pending.writeBytes(packet.body());nextSequence=(sequence+1)&65535;
                if(packet.fragment()==3)return null;
                body=pending.toByteArray();pending=null;
            }
            default -> throw new IllegalArgumentException("Invalid recorder fragment flag");
        }
        List<byte[]> nalus=nalus(body);
        if(nalus.isEmpty())return null;
        String detected=detect(nalus);
        if(detected!=null&&!detected.equals(codec)){codec=detected;sps=null;pps=null;vps=null;ready=false;}
        if(codec==null)return null;
        boolean key=false,video=false;
        for(byte[] nal:nalus){
            int type="hevc".equals(codec)?(nal[0]>>>1)&63:nal[0]&31;
            if("hevc".equals(codec)){
                if(type==32)vps=nal;if(type==33)sps=nal;if(type==34)pps=nal;
                if(type>=16&&type<=21)key=true;if(type<=31)video=true;
            }else{
                if(type==7)sps=nal;if(type==8)pps=nal;if(type==5)key=true;if(type>=1&&type<=5)video=true;
            }
        }
        if(!video)return null;
        if(key&&sps!=null&&pps!=null&&(!"hevc".equals(codec)||vps!=null))ready=true;
        if(!ready)return null;
        var output=new ByteArrayOutputStream();
        if(key){if(vps!=null)append(output,vps);append(output,sps);append(output,pps);}
        for(byte[] nal:nalus)append(output,nal);
        return new Frame(output.toByteArray(),time(packet.timestamp(),nowMillis),key,codec);
    }

    /** Device millisecond clock with bounded drift; reset/jumps use receipt time without rewinding. */
    private long time(long device,long wall){
        if(firstWall<0){firstWall=wall;lastWall=wall;lastDevice=device;return 0;}
        long elapsed=Math.max(1,Math.min(2000,wall-lastWall));
        long delta=device-lastDevice;
        if(delta<1||delta>2000)delta=elapsed;
        long candidate=outputTime+delta,receipt=Math.max(0,wall-firstWall);
        long correction=Math.max(-5,Math.min(5,receipt-candidate));
        outputTime=Math.max(outputTime+1,candidate+correction);
        lastWall=wall;lastDevice=device;return outputTime;
    }
    private static void append(ByteArrayOutputStream output,byte[] nal){output.writeBytes(new byte[]{0,0,0,1});output.writeBytes(nal);}
    private static String detect(List<byte[]> nalus){
        for(byte[] nal:nalus){int first=nal[0]&255;
            if(nal.length>1&&(first==0x40||first==0x42||first==0x44)&&(nal[1]&7)!=0)return "hevc";
            int type=first&31;if(type==7||type==8)return "h264";
        }return null;
    }
    static List<byte[]> nalus(byte[] body){
        if(body.length>MAX_FRAME)throw new IllegalArgumentException("Recorder frame exceeds limit");
        var result=new ArrayList<byte[]>();int first=start(body,0);
        if(first>=0&&first<=16){
            int cursor=first;
            while(cursor>=0){int size=body[cursor+2]==1?3:4,from=cursor+size,next=start(body,from),end=next<0?body.length:next;
                if(end>from)result.add(Arrays.copyOfRange(body,from,end));cursor=next;
            }
        }else{
            int offset=0;
            while(offset<body.length){
                if(body.length-offset<4)throw new IllegalArgumentException("Incomplete length-prefixed video frame");
                long size=Integer.toUnsignedLong(java.nio.ByteBuffer.wrap(body,offset,4).getInt());offset+=4;
                if(size<1||size>body.length-offset)throw new IllegalArgumentException("Invalid video NAL length");
                result.add(Arrays.copyOfRange(body,offset,offset+(int)size));offset+=(int)size;
            }
        }
        if(result.size()>4096)throw new IllegalArgumentException("Too many video NAL units");
        return result;
    }
    private static int start(byte[] bytes,int offset){for(int i=offset;i+2<bytes.length;i++)if(bytes[i]==0&&bytes[i+1]==0&&(bytes[i+2]==1||i+3<bytes.length&&bytes[i+2]==0&&bytes[i+3]==1))return i;return -1;}
}
