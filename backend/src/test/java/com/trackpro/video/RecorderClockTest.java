package com.trackpro.video;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class RecorderClockTest {
    @Test void pacedSamplesConfirmOffsetButReplayBurstsAndFrozenFixesCannot(){
        var clock=new RecorderClock(mock(org.springframework.jdbc.core.JdbcTemplate.class),"UTC");UUID paced=UUID.randomUUID(),burst=UUID.randomUUID(),frozen=UUID.randomUUID();long now=Instant.parse("2026-11-28T12:00:00Z").toEpochMilli();
        for(int n=0;n<3;n++)assertNull(clock.observe(paced,now+n*60000-3600000,now+n*60000));assertEquals(3600000L,clock.observe(paced,now+180000-3600000,now+180000));
        for(int n=0;n<12;n++){assertNull(clock.observe(burst,now+n*60000-3600000,now+n*100));assertNull(clock.observe(frozen,now-3600000,now+n*60000));}
    }
    @Test void bufferedReadsApplyConfirmedOffsetWithoutTeachingANewOne(){
        var jdbc=mock(org.springframework.jdbc.core.JdbcTemplate.class);UUID device=UUID.randomUUID();when(jdbc.queryForList(anyString(),eq(device))).thenReturn(List.of(Map.of("device_timezone","UTC","clock_offset_ms",3600000L)));var clock=new RecorderClock(jdbc,"UTC");
        var reading=clock.read(device,"2026-11-27T10:00:00",false);assertEquals(Instant.parse("2026-11-27T11:00:00Z"),reading.corrected());verify(jdbc,never()).update(anyString(),any(Object[].class));assertEquals("UNKNOWN",clock.read(device,null,false).state());
    }
}
