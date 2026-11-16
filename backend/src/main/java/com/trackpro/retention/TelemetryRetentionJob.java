package com.trackpro.retention;

import java.sql.Timestamp;
import java.time.*;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Bounded raw-telemetry retention (D3). Off unless trackpro.retention.telemetry.enabled=true.
 *
 * <p>Deletes telemetry_events older than the configured number of days in small committed batches
 * until the batch comes back short or the time budget is spent; the next run continues. No foreign
 * key references telemetry_events (verified across V1–V60), so deletes never orphan other rows.
 * Rows still queued for alert evaluation (PENDING/RETRY) and each device's newest observation are kept,
 * so latest-position views never go empty because of retention. telemetry_events ids are random UUIDs,
 * so batches are selected by event_time through the V60 BRIN index rather than by id order.
 */
@Component
@ConditionalOnProperty(prefix="trackpro.retention.telemetry",name="enabled",havingValue="true")
public class TelemetryRetentionJob {
    private static final Logger log=LoggerFactory.getLogger(TelemetryRetentionJob.class);
    public static final String DELETE_BATCH="""
            DELETE FROM telemetry_events WHERE id IN (
                SELECT t.id FROM telemetry_events t
                WHERE t.event_time < ?
                  AND NOT EXISTS (SELECT 1 FROM telemetry_alert_jobs j WHERE j.event_id=t.id)
                  AND EXISTS (SELECT 1 FROM telemetry_events n WHERE n.device_id=t.device_id AND n.event_time>t.event_time)
                LIMIT ? FOR UPDATE SKIP LOCKED)
            """;
    static final int MIN_DAYS=30;

    private final JdbcTemplate jdbc;
    private final int days,batchSize;
    private final Duration budget;
    private final Clock clock;
    private final LongSupplier nanos;

    public TelemetryRetentionJob(JdbcTemplate jdbc,
            @Value("${trackpro.retention.telemetry.days:365}") int days,
            @Value("${trackpro.retention.telemetry.batch-size:5000}") int batchSize,
            @Value("${trackpro.retention.telemetry.max-run-seconds:120}") int maxRunSeconds){
        this(jdbc,days,batchSize,Duration.ofSeconds(maxRunSeconds),Clock.systemUTC(),System::nanoTime);
    }

    TelemetryRetentionJob(JdbcTemplate jdbc,int days,int batchSize,Duration budget,Clock clock,LongSupplier nanos){
        if(days<MIN_DAYS)throw new IllegalStateException("trackpro.retention.telemetry.days must be at least "+MIN_DAYS);
        if(batchSize<1||batchSize>50_000)throw new IllegalStateException("trackpro.retention.telemetry.batch-size must be 1..50000");
        if(budget.isNegative()||budget.isZero())throw new IllegalStateException("trackpro.retention.telemetry.max-run-seconds must be positive");
        this.jdbc=jdbc;this.days=days;this.batchSize=batchSize;this.budget=budget;this.clock=clock;this.nanos=nanos;
    }

    @Scheduled(cron="${trackpro.retention.telemetry.cron:0 40 2 * * *}",zone="UTC")
    public void scheduled(){
        try{purge();}catch(RuntimeException failure){log.warn("Telemetry retention batch failed: {}",failure.getClass().getSimpleName());}
    }

    /** @return rows deleted during this bounded run. */
    public long purge(){
        // event_time is stored as UTC wall time (timestamp without time zone).
        var cutoff=Timestamp.valueOf(LocalDateTime.now(clock).minusDays(days));
        long started=nanos.getAsLong(),deleted=0;int batches=0;
        while(true){
            int removed=jdbc.update(DELETE_BATCH,cutoff,batchSize);
            deleted+=removed;batches++;
            if(removed<batchSize)break;
            if(nanos.getAsLong()-started>=budget.toNanos()){log.info("Telemetry retention paused at its time budget; continuing next run");break;}
        }
        if(deleted>0)log.info("Telemetry retention removed {} rows older than {} days in {} batches",deleted,days,batches);
        return deleted;
    }
}
