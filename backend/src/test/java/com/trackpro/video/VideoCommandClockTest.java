package com.trackpro.video;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class VideoCommandClockTest {
    @Test void confirmedOffsetRoundTripsPlatformTimesAndOverridesUntrustedMetadata(){
        UUID device=UUID.randomUUID();var clock=mock(RecorderClock.class);when(clock.snapshot(device)).thenReturn(new RecorderClock.Snapshot("Africa/Lagos",3600000,true));var helper=new VideoCommandClock(clock);var input=new ObjectMapper().createObjectNode().put("startTime","2026-11-28T12:00:00Z").put("endTime","2026-11-28T13:00:00Z");input.putObject("_clock").put("offsetMillis",-1);
        var prepared=helper.prepare(device,input);assertEquals("2026-11-28T12:00",prepared.path("startTime").asText());assertEquals(3600000,prepared.path("_clock").path("offsetMillis").asLong());assertEquals(Instant.parse("2026-11-28T12:00:00Z"),VideoCommandClock.platformTime(prepared,"startTime",ZoneOffset.UTC));
        when(clock.snapshot(device)).thenReturn(new RecorderClock.Snapshot("UTC",0,false));assertEquals("Africa/Lagos",VideoCommandClock.stored(prepared,ZoneOffset.UTC).timezone());assertEquals(Instant.parse("2026-11-28T12:00:00Z"),VideoCommandClock.platformTime(prepared,"startTime",ZoneOffset.UTC));
    }
    @Test void legacyNaiveSourceTimesRetainWireMeaningAndStoredFallbackIsStable(){
        UUID device=UUID.randomUUID();var clock=mock(RecorderClock.class);when(clock.snapshot(device)).thenReturn(new RecorderClock.Snapshot("UTC",-3600000,true));var helper=new VideoCommandClock(clock);var arguments=new ObjectMapper().createObjectNode().put("seekTime","2026-11-28T12:30:00");var prepared=helper.prepare(device,arguments);
        assertEquals("2026-11-28T12:30",prepared.path("seekTime").asText());assertEquals(Instant.parse("2026-11-28T11:30:00Z"),VideoCommandClock.platformTime(prepared,"seekTime",ZoneOffset.UTC));assertNull(VideoCommandClock.platformTime(prepared,"endTime",ZoneOffset.UTC));
    }
    @Test void preparedRecordingArgumentsEncodeWithoutSendingClockMetadata(){
        UUID device=UUID.randomUUID();var clock=mock(RecorderClock.class);when(clock.snapshot(device)).thenReturn(new RecorderClock.Snapshot("Africa/Nairobi",0,false));var helper=new VideoCommandClock(clock);
        var input=new ObjectMapper().createObjectNode().put("channel",1).put("startTime","2026-11-28T12:00:00Z").put("endTime","2026-11-28T12:05:00Z");var prepared=helper.prepare(device,input);
        assertTrue(prepared.has("_clock"));var command=assertDoesNotThrow(()->RecorderProtocol.encode("recordings",prepared));assertFalse(command.safeArguments().containsKey("_clock"));assertTrue(prepared.has("_clock"),"stored arguments keep the clock snapshot");
    }
}
