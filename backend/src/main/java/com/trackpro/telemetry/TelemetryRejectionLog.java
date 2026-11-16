package com.trackpro.telemetry;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Durable quarantine for individual records that can never be stored (invalid coordinates, clock far ahead, ...).
 * Storage is one counter row per tracker and reason, so a misbehaving tracker cannot grow it without bound.
 * Failures propagate: a packet is acknowledged only after its rejected records are durably counted.
 */
@Service
public class TelemetryRejectionLog {
    public static final String INVALID_RECORD="INVALID_RECORD";
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;
    public TelemetryRejectionLog(JdbcTemplate jdbc,PlatformTransactionManager manager){
        this.jdbc=jdbc;tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(10);
    }

    public void record(UUID deviceId,String reason,Instant eventTime){
        String code=reason==null||reason.isBlank()?INVALID_RECORD:reason.length()>64?reason.substring(0,64):reason;
        Timestamp now=Timestamp.from(Instant.now()),sample=eventTime==null?null:Timestamp.from(eventTime);
        // A concurrent first insert aborts this transaction on PostgreSQL; the retry then takes the update path.
        for(int attempt=0;;attempt++)try{
            tx.executeWithoutResult(status->{
                if(increment(deviceId,code,now,sample)==0)
                    jdbc.update("INSERT INTO telemetry_rejections(device_id,reason,rejected_count,first_rejected_at,last_rejected_at,last_event_time) VALUES(?,?,1,?,?,?)",deviceId,code,now,now,sample);
            });
            return;
        }catch(DuplicateKeyException concurrent){if(attempt>0)throw concurrent;}
    }

    public long count(UUID deviceId,String reason){
        var rows=jdbc.queryForList("SELECT rejected_count FROM telemetry_rejections WHERE device_id=? AND reason=?",Long.class,deviceId,reason);
        return rows.isEmpty()?0:rows.get(0);
    }

    private int increment(UUID deviceId,String reason,Timestamp now,Timestamp sample){
        return jdbc.update("UPDATE telemetry_rejections SET rejected_count=rejected_count+1,last_rejected_at=?,last_event_time=? WHERE device_id=? AND reason=?",now,sample,deviceId,reason);
    }
}
