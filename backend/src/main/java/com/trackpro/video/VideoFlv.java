package com.trackpro.video;

import java.io.*;
import java.util.*;

/** AVC FLV carries corrected presentation timestamps into ffmpeg, avoiding raw-H264 clock guesses. */
final class VideoFlv {
    private boolean started;
    byte[] encode(RecorderFrames.Frame frame) {
        if(!"h264".equals(frame.codec()))throw new IllegalArgumentException("AVC muxer requires H.264");
        var output=new ByteArrayOutputStream();var nalus=RecorderFrames.nalus(frame.annexB());
        if(!started){
            byte[] sps=nalus.stream().filter(nal->(nal[0]&31)==7).findFirst().orElseThrow(()->new IllegalArgumentException("Missing AVC SPS"));
            byte[] pps=nalus.stream().filter(nal->(nal[0]&31)==8).findFirst().orElseThrow(()->new IllegalArgumentException("Missing AVC PPS"));
            if(!frame.keyframe()||sps.length<4||sps.length>65535||pps.length>65535)throw new IllegalArgumentException("Invalid AVC initialization");
            output.writeBytes(new byte[]{'F','L','V',1,1,0,0,0,9,0,0,0,0});
            var config=new ByteArrayOutputStream();config.writeBytes(new byte[]{0x17,0,0,0,0,1,sps[1],sps[2],sps[3],(byte)255,(byte)225});
            u16(config,sps.length);config.writeBytes(sps);config.write(1);u16(config,pps.length);config.writeBytes(pps);tag(output,0,config.toByteArray());started=true;
        }
        var body=new ByteArrayOutputStream();body.write(frame.keyframe()?0x17:0x27);body.writeBytes(new byte[]{1,0,0,0});
        for(byte[] nal:nalus){u32(body,nal.length);body.writeBytes(nal);}
        tag(output,frame.timestamp(),body.toByteArray());return output.toByteArray();
    }
    private static void tag(ByteArrayOutputStream output,long time,byte[] body){
        output.write(9);u24(output,body.length);u24(output,(int)time);output.write((int)(time>>>24)&255);u24(output,0);output.writeBytes(body);u32(output,11+body.length);
    }
    private static void u16(ByteArrayOutputStream out,int n){out.write(n>>>8&255);out.write(n&255);}
    private static void u24(ByteArrayOutputStream out,int n){out.write(n>>>16&255);u16(out,n);}
    private static void u32(ByteArrayOutputStream out,int n){out.write(n>>>24&255);u24(out,n);}
}
