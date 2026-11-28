package com.trackpro.video;

import com.trackpro.mettax.MettaCodec;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordingResourcesTest {
    static byte[] item(int channel,String start,String end,long size){return new MettaCodec.Writer().u8(channel).bytes(MettaCodec.time(start)).bytes(MettaCodec.time(end)).u64(-1L).u8(2).u8(1).u8(1).u32(size).array();}
    @Test void acceptsPartialListsAndPreservesUnsignedFlagsSizeAndConfiguredClock(){
        byte[] data=new MettaCodec.Writer().u16(123).u32(10).bytes(item(32,"2026-11-28T12:00:00","2026-11-28T12:01:00",0xffffffffL)).array();
        var result=RecordingResources.decode(data,ZoneId.of("Africa/Lagos"));assertEquals(123,result.sequence());assertEquals(10,result.total());assertEquals(1,result.resources().size());var resource=result.resources().get(0);
        assertEquals(Instant.parse("2026-11-28T11:00:00Z"),resource.start());assertEquals("ffffffffffffffff",resource.alarmFlags());assertEquals(0xffffffffL,resource.bytes());assertEquals(64,resource.key().length());
        var changed=new RecordingResources.Resource(resource.channel(),resource.start(),resource.end(),"0000000000000000",2,1,1,100);assertEquals(resource.key(),changed.key());
    }
    @Test void refusesInvalidChannelsWindowsCountsAndTruncatedLists(){
        assertThrows(IllegalArgumentException.class,()->RecordingResources.decode(new byte[5],ZoneOffset.UTC));
        assertThrows(IllegalArgumentException.class,()->RecordingResources.decode(new MettaCodec.Writer().u16(1).u32(10001).array(),ZoneOffset.UTC));
        assertThrows(IllegalArgumentException.class,()->RecordingResources.decode(new MettaCodec.Writer().u16(1).u32(0).bytes(item(1,"2026-11-28T12:00:00","2026-11-28T12:01:00",1)).array(),ZoneOffset.UTC));
        for(int channel:new int[]{0,33})assertThrows(IllegalArgumentException.class,()->RecordingResources.decode(new MettaCodec.Writer().u16(1).u32(1).bytes(item(channel,"2026-11-28T12:00:00","2026-11-28T12:01:00",1)).array(),ZoneOffset.UTC));
        assertThrows(IllegalArgumentException.class,()->RecordingResources.decode(new MettaCodec.Writer().u16(1).u32(1).bytes(item(1,"2026-11-28T12:01:00","2026-11-28T12:00:00",1)).array(),ZoneOffset.UTC));
    }
}
