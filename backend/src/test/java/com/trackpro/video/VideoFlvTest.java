package com.trackpro.video;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VideoFlvTest {
    @Test void writesAvcConfigurationBeforeFramesAndKeepsCorrectedTimestamps(){
        byte[] key={0,0,0,1,0x67,0x42,0,30,0,0,0,1,0x68,1,0,0,0,1,0x65,1};
        var mux=new VideoFlv();byte[] first=mux.encode(new RecorderFrames.Frame(key,0,true,"h264"));
        assertEquals('F',first[0]);assertEquals('L',first[1]);assertEquals('V',first[2]);assertEquals(9,first[13]);assertEquals(0x17,first[24]);assertEquals(0,first[25]);
        byte[] next=mux.encode(new RecorderFrames.Frame(new byte[]{0,0,1,0x41,1},0x01020304,false,"h264"));
        assertEquals(9,next[0]);assertEquals(2,next[4]);assertEquals(3,next[5]);assertEquals(4,next[6]);assertEquals(1,next[7]);assertEquals(0x27,next[11]);assertEquals(1,next[12]);
    }
    @Test void refusesToInitializeWithoutDecodableAvcKeyframe(){
        assertThrows(IllegalArgumentException.class,()->new VideoFlv().encode(new RecorderFrames.Frame(new byte[]{0,0,1,0x41,1},0,false,"h264")));
        assertThrows(IllegalArgumentException.class,()->new VideoFlv().encode(new RecorderFrames.Frame(new byte[]{0,0,1,0x40,1},0,true,"hevc")));
    }
}
