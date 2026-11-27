package com.trackpro.service;

import com.trackpro.model.FuelReading;
import com.trackpro.repository.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

/** A durable, bounded replay queue lets late observations reach event detection without becoming live alerts. */
@Service
public class FuelHistoryReconciliation {
    private final JdbcTemplate jdbc;private final FuelReadingRepository readings;private final FuelDetectionService detections;
    private final TransactionTemplate tx;private final boolean enabled;
    public FuelHistoryReconciliation(JdbcTemplate jdbc,FuelReadingRepository readings,FuelDetectionService detections,
            PlatformTransactionManager manager,@Value("${trackpro.fuel.reconciliation-enabled:true}") boolean enabled){
        this.jdbc=jdbc;this.readings=readings;this.detections=detections;this.enabled=enabled;tx=new TransactionTemplate(manager);tx.setTimeout(20);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(FuelReading reading){
        var id=reading.getDevice().getId();Timestamp at=Timestamp.from(reading.getEventTime().minusSeconds(900));
        int updated=jdbc.update("""
            UPDATE fuel_reconcile_jobs SET from_time=CASE WHEN completed=true OR cursor_time>=? OR from_time>? THEN ? ELSE from_time END,
              cursor_time=CASE WHEN cursor_time>=? THEN NULL ELSE cursor_time END,
              cursor_id=CASE WHEN cursor_time>=? THEN NULL ELSE cursor_id END,completed=false WHERE sensor_id=?
            """,Timestamp.from(reading.getEventTime()),at,at,Timestamp.from(reading.getEventTime()),Timestamp.from(reading.getEventTime()),id);
        if(updated==0)jdbc.update("INSERT INTO fuel_reconcile_jobs(sensor_id,from_time,completed) VALUES(?,?,false)",id,at);
    }
    @Scheduled(fixedDelayString="${trackpro.fuel.reconcile-ms:10000}",initialDelayString="${trackpro.fuel.reconcile-initial-ms:30000}")
    public void replay(){
        if(!enabled)return;
        var sensors=jdbc.queryForList("SELECT sensor_id FROM fuel_reconcile_jobs WHERE completed=false ORDER BY last_attempt_at NULLS FIRST,sensor_id LIMIT 10",UUID.class);
        for(var sensor:sensors){
            try{tx.executeWithoutResult(status->batch(sensor));}
            catch(RuntimeException failure){jdbc.update("UPDATE fuel_reconcile_jobs SET last_attempt_at=CURRENT_TIMESTAMP,last_error=? WHERE sensor_id=?",failure.getClass().getSimpleName(),sensor);}
        }
    }
    private void batch(UUID sensor){
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",sensor);
        var jobs=jdbc.queryForList("SELECT * FROM fuel_reconcile_jobs WHERE sensor_id=? FOR UPDATE",sensor);if(jobs.isEmpty())return;
        var job=jobs.get(0);Instant from=SqlInstant.read(job.get("from_time"));Instant cursor=job.get("cursor_time")==null?Instant.EPOCH:SqlInstant.read(job.get("cursor_time"));
        UUID cursorId=job.get("cursor_id")==null?new UUID(0,0):(UUID)job.get("cursor_id");
        Instant chunkStart=cursor.isAfter(from)?cursor:from;
        var ids=jdbc.queryForList("""
            SELECT f.id FROM fuel_readings f JOIN devices d ON d.id=f.device_id WHERE f.device_id=? AND d.archived_at IS NULL
              AND f.event_time>=? AND (d.data_visible_from IS NULL OR f.event_time>=d.data_visible_from)
              AND (f.event_time>? OR (f.event_time=? AND f.id>?)) ORDER BY f.event_time,f.id LIMIT 100
            """,UUID.class,sensor,Timestamp.from(from),Timestamp.from(cursor),Timestamp.from(cursor),cursorId);
        for(var id:ids){var reading=readings.findById(id).orElse(null);if(reading==null)continue;detections.observe(reading);cursor=reading.getEventTime();cursorId=id;}
        if(!ids.isEmpty()){
            var affected=events.automaticInWindow(sensor,chunkStart.minusSeconds(1800),cursor.plusSeconds(900),org.springframework.data.domain.PageRequest.of(0,201));
            if(affected.size()>200)throw new IllegalStateException("Fuel replay event window exceeds its bound");
            affected.forEach(detections::reassess);
        }
        jdbc.update("UPDATE fuel_reconcile_jobs SET cursor_time=?,cursor_id=?,completed=?,last_attempt_at=CURRENT_TIMESTAMP,last_error=NULL WHERE sensor_id=?",Timestamp.from(cursor),cursorId,ids.size()<100,sensor);
    }
    @org.springframework.beans.factory.annotation.Autowired private FuelDetectionRepository events;
}
