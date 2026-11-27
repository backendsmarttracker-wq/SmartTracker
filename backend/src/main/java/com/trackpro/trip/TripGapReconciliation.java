package com.trackpro.trip;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.service.SqlInstant;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Buffered positions (uploaded after a coverage gap) bypass live trip detection. This durable, bounded queue replays
 * them per device through {@link TripGapSegmenter} and records the journeys that live detection never saw. Existing
 * trips always split the replay, so recovered trips never overlap or duplicate them.
 */
@Service
public class TripGapReconciliation {
    static final int BATCH=500;
    private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final TransactionTemplate tx;private final boolean enabled;
    public TripGapReconciliation(JdbcTemplate jdbc,ObjectMapper mapper,PlatformTransactionManager manager,
            @Value("${trackpro.trips.reconciliation-enabled:true}") boolean enabled){
        this.jdbc=jdbc;this.mapper=mapper;this.enabled=enabled;tx=new TransactionTemplate(manager);tx.setTimeout(30);
    }

    /** Queues (or rewinds) the device's replay so it covers a late position observed at {@code eventTime}. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(UUID deviceId,Instant eventTime){
        Timestamp at=Timestamp.from(eventTime.minus(TripSegmentation.GAP).minus(TripSegmentation.STOP));
        Timestamp observed=Timestamp.from(eventTime);
        int updated=jdbc.update("""
            UPDATE trip_reconcile_jobs SET
              cursor_time=CASE WHEN completed=true OR cursor_time>=? OR from_time>? THEN NULL ELSE cursor_time END,
              cursor_id=CASE WHEN completed=true OR cursor_time>=? OR from_time>? THEN NULL ELSE cursor_id END,
              state_json=CASE WHEN completed=true OR cursor_time>=? OR from_time>? THEN NULL ELSE state_json END,
              from_time=CASE WHEN completed=true OR cursor_time>=? OR from_time>? THEN ? ELSE from_time END,
              completed=false WHERE device_id=?
            """,observed,at,observed,at,observed,at,observed,at,at,deviceId);
        if(updated==0)jdbc.update("INSERT INTO trip_reconcile_jobs(device_id,from_time,completed) VALUES(?,?,false)",deviceId,at);
    }

    @Scheduled(fixedDelayString="${trackpro.trips.reconcile-ms:15000}",initialDelayString="${trackpro.trips.reconcile-initial-ms:45000}")
    public void replay(){
        if(!enabled)return;
        var devices=jdbc.queryForList("SELECT device_id FROM trip_reconcile_jobs WHERE completed=false ORDER BY last_attempt_at NULLS FIRST,device_id LIMIT 10",UUID.class);
        for(var device:devices){
            try{tx.executeWithoutResult(status->batch(device,Instant.now()));}
            catch(RuntimeException failure){jdbc.update("UPDATE trip_reconcile_jobs SET last_attempt_at=CURRENT_TIMESTAMP,last_error=? WHERE device_id=?",failure.getClass().getSimpleName(),device);}
        }
    }

    /** One bounded step: at most {@link #BATCH} positions, checkpointed so a restart resumes exactly where it stopped. */
    int batch(UUID device,Instant now){
        var locked=jdbc.queryForList("SELECT id,organisation_id,owner_user_id FROM devices WHERE id=? AND archived_at IS NULL FOR UPDATE",device);
        if(locked.isEmpty()){jdbc.update("UPDATE trip_reconcile_jobs SET completed=true,last_attempt_at=CURRENT_TIMESTAMP WHERE device_id=?",device);return 0;}
        var jobs=jdbc.queryForList("SELECT * FROM trip_reconcile_jobs WHERE device_id=? FOR UPDATE",device);if(jobs.isEmpty())return 0;
        var job=jobs.get(0);
        Instant from=SqlInstant.read(job.get("from_time"));
        Instant cursor=job.get("cursor_time")==null?Instant.EPOCH:SqlInstant.read(job.get("cursor_time"));
        UUID cursorId=job.get("cursor_id")==null?new UUID(0,0):(UUID)job.get("cursor_id");
        var segmenter=new TripGapSegmenter(TripGapSegmenter.decode((String)job.get("state_json"),mapper));
        var rows=jdbc.queryForList("""
            SELECT t.id,t.event_time,t.latitude,t.longitude,t.speed_kph FROM telemetry_events t JOIN devices d ON d.id=t.device_id
             WHERE t.device_id=? AND t.event_time>=? AND t.event_time<=? AND t.latitude IS NOT NULL AND t.longitude IS NOT NULL
               AND (t.gps_fix IS NULL OR t.gps_fix=true) AND (d.data_visible_from IS NULL OR t.event_time>=d.data_visible_from)
               AND (t.event_time>? OR (t.event_time=? AND t.id>?)) ORDER BY t.event_time,t.id LIMIT ?
            """,device,Timestamp.from(from),Timestamp.from(now),Timestamp.from(cursor),Timestamp.from(cursor),cursorId,BATCH);
        int recovered=0;
        if(!rows.isEmpty()){
            Instant first=SqlInstant.read(rows.get(0).get("event_time")),last=SqlInstant.read(rows.get(rows.size()-1).get("event_time"));
            var covered=jdbc.query("SELECT started_at,ended_at FROM trips WHERE device_id=? AND started_at<=? AND (ended_at IS NULL OR ended_at>=?)",
                (r,i)->new TripGapSegmenter.Covered(r.getTimestamp(1).toInstant(),r.getTimestamp(2)==null?null:r.getTimestamp(2).toInstant()),
                device,Timestamp.from(last),Timestamp.from(first.minus(TripSegmentation.CAP)));
            for(var row:rows){
                Instant at=SqlInstant.read(row.get("event_time"));
                segmenter.accept(new TripGapSegmenter.Point(at,((Number)row.get("latitude")).doubleValue(),((Number)row.get("longitude")).doubleValue(),
                    row.get("speed_kph")==null?null:((Number)row.get("speed_kph")).doubleValue()),covered);
                cursor=at;cursorId=(UUID)row.get("id");
            }
        }
        boolean done=rows.size()<BATCH;
        if(done)segmenter.finishQuietTail(now);
        for(var segment:segmenter.drain())recovered+=record(device,segment);
        jdbc.update("UPDATE trip_reconcile_jobs SET cursor_time=?,cursor_id=?,state_json=?,completed=?,last_attempt_at=CURRENT_TIMESTAMP,last_error=NULL WHERE device_id=?",
            Timestamp.from(cursor),cursorId,TripGapSegmenter.encode(segmenter.state(),mapper),done&&segmenter.state().start==null,device);
        return recovered;
    }

    /** Inserts a recovered trip unless any existing trip of the device overlaps it. */
    private int record(UUID device,TripGapSegmenter.Segment segment){
        return jdbc.update("""
            INSERT INTO trips(id,device_id,started_at,ended_at,last_location_at,last_moving_at,status,created_at)
            SELECT ?,?,?,?,?,?,'COMPLETED',CURRENT_TIMESTAMP WHERE NOT EXISTS(
              SELECT 1 FROM trips o WHERE o.device_id=? AND o.started_at<=? AND (o.ended_at IS NULL OR o.ended_at>=?))
            """,UUID.randomUUID(),device,Timestamp.from(segment.from()),Timestamp.from(segment.to()),Timestamp.from(segment.to()),Timestamp.from(segment.to()),
            device,Timestamp.from(segment.to()),Timestamp.from(segment.from()));
    }
}
