package com.trackpro.video;

import com.trackpro.mettax.MettaMedia;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecorderFramesTest {
    private static final byte[] KEY={0,0,0,1,0x67,0x42,0,30,0,0,0,1,0x68,1,0,0,0,1,0x65,1};
    private static final byte[] P={0,0,1,0x41,1};
    private static MettaMedia.Packet packet(int sequence,int fragment,long clock,byte[] bytes){return new MettaMedia.Packet("999000123456",1,98,0,fragment,sequence,clock,bytes);}
    @Test void waitsForParameterSetsAndKeyframeAndDoesNotMistakeH264PForHevc(){
        var frames=new RecorderFrames();assertNull(frames.accept(packet(1,0,1000,P),10000));
        var key=frames.accept(packet(2,0,1200,KEY),10200);assertNotNull(key);assertEquals("h264",key.codec());assertTrue(key.keyframe());
        var p=frames.accept(packet(3,0,1400,P),10400);assertNotNull(p);assertFalse(p.keyframe());assertEquals(200,p.timestamp());
    }
    @Test void missingMiddleAndDuplicatePacketsCannotProduceCorruptFramesAndKeyframeRecovers(){
        var frames=new RecorderFrames();assertNull(frames.accept(packet(65534,1,1000,Arrays.copyOfRange(KEY,0,10)),10000));
        assertNull(frames.accept(packet(0,2,1000,Arrays.copyOfRange(KEY,10,KEY.length)),10001));
        assertNull(frames.accept(packet(1,0,1200,P),10200));
        assertNotNull(frames.accept(packet(2,0,1400,KEY),10400));
        assertNull(frames.accept(packet(2,0,1400,KEY),10401));
        assertNotNull(frames.accept(packet(3,0,1600,P),10600));
    }
    @Test void sequenceWrapAndCompleteFragmentsWorkButExpiredAssemblyIsDropped(){
        var frames=new RecorderFrames();assertNull(frames.accept(packet(65535,1,1000,Arrays.copyOfRange(KEY,0,10)),10000));
        assertNotNull(frames.accept(packet(0,2,1000,Arrays.copyOfRange(KEY,10,KEY.length)),10001));
        assertNull(frames.accept(packet(1,1,1200,Arrays.copyOfRange(KEY,0,10)),10200));
        assertNull(frames.accept(packet(2,2,1200,Arrays.copyOfRange(KEY,10,KEY.length)),13000));
        assertNull(frames.accept(packet(3,0,1400,P),13200));
    }
    @Test void resetsAndLargeClockJumpsRemainMonotonicWithoutLongPlaybackStalls(){
        var frames=new RecorderFrames();assertEquals(0,frames.accept(packet(1,0,5000,KEY),10000).timestamp());
        long reset=frames.accept(packet(2,0,0,P),10200).timestamp();assertEquals(200,reset);
        long jump=frames.accept(packet(3,0,9000000,P),10400).timestamp();assertEquals(400,jump);
    }
    @Test void acceptsAvccAndRejectsTruncatedAndOversizedNalLengths(){
        var nalus=RecorderFrames.nalus(new byte[]{0,0,0,2,0x67,1,0,0,0,2,0x68,1});assertEquals(2,nalus.size());
        assertThrows(IllegalArgumentException.class,()->RecorderFrames.nalus(new byte[]{0,0,0,100,0x67}));
        assertThrows(IllegalArgumentException.class,()->RecorderFrames.nalus(new byte[]{1,2}));
        assertThrows(IllegalArgumentException.class,()->RecorderFrames.nalus(new byte[2_000_001]));
    }
}
