package com.trackpro.retention;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelemetryRetentionJobTest {
    final Clock clock=Clock.fixed(Instant.parse("2026-11-16T00:00:00Z"),ZoneOffset.UTC);

    @Test void stopsWhenABatchComesBackShort(){
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.update(eq(TelemetryRetentionJob.DELETE_BATCH),any(Timestamp.class),eq(100))).thenReturn(100,100,7);
        var job=new TelemetryRetentionJob(jdbc,90,100,Duration.ofMinutes(5),clock,System::nanoTime);
        assertEquals(207,job.purge());
        verify(jdbc,times(3)).update(eq(TelemetryRetentionJob.DELETE_BATCH),eq(Timestamp.valueOf(LocalDateTime.parse("2026-08-18T00:00:00"))),eq(100));
    }

    @Test void stopsAtTheTimeBudgetEvenWhileRowsRemain(){
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.update(anyString(),any(Timestamp.class),anyInt())).thenReturn(50);
        var now=new AtomicLong();
        var job=new TelemetryRetentionJob(jdbc,90,50,Duration.ofSeconds(10),clock,()->now.getAndAdd(Duration.ofSeconds(4).toNanos()));
        assertEquals(150,job.purge());
        verify(jdbc,times(3)).update(anyString(),any(Timestamp.class),anyInt());
    }

    @Test void refusesUnsafeSettings(){
        var jdbc=mock(JdbcTemplate.class);
        assertThrows(IllegalStateException.class,()->new TelemetryRetentionJob(jdbc,7,100,Duration.ofSeconds(1),clock,System::nanoTime));
        assertThrows(IllegalStateException.class,()->new TelemetryRetentionJob(jdbc,90,0,Duration.ofSeconds(1),clock,System::nanoTime));
        assertThrows(IllegalStateException.class,()->new TelemetryRetentionJob(jdbc,90,100,Duration.ZERO,clock,System::nanoTime));
        verifyNoInteractions(jdbc);
    }

    @Test void keepsQueuedAlertWorkAndEachDevicesNewestRow(){
        String sql=TelemetryRetentionJob.DELETE_BATCH;
        assertTrue(sql.contains("NOT EXISTS (SELECT 1 FROM telemetry_alert_jobs j WHERE j.event_id=t.id)"));
        assertTrue(sql.contains("n.event_time>t.event_time"));
        assertTrue(sql.contains("SKIP LOCKED"));
    }

    @Test void isNotCreatedUnlessExplicitlyEnabled(){
        var condition=TelemetryRetentionJob.class.getAnnotation(org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertEquals("true",condition.havingValue());assertFalse(condition.matchIfMissing());
        assertTrue(Arrays.asList(condition.name()).contains("enabled"));
    }
}
