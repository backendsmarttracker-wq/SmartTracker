package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** A durable at-most-once submission claim. Ambiguous engine controls are never replayed automatically. */
@Service
public class DeviceCommandLedger {
    private static final Logger log=LoggerFactory.getLogger(DeviceCommandLedger.class);
    /** Engine/relay controls whose submission must be claimed before any provider or camera I/O. */
    public static final Set<String> ACTIONS=Set.of("IMMOBILISE","MOBILISE","CAMERA_RELAY_112","CAMERA_RELAY_113");
    static final Set<String> OUTCOMES=Set.of("SENT","PENDING","DELIVERED","FAILED","UNCONFIRMED","REJECTED");
    private final NamedParameterJdbcTemplate jdbc;private final TransactionTemplate tx;
    private Duration staleAfter=Duration.ofMinutes(5);
    public DeviceCommandLedger(NamedParameterJdbcTemplate jdbc,PlatformTransactionManager manager){this.jdbc=jdbc;tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(10);}
    @Value("${trackpro.device-commands.submitting-timeout-seconds:300}")
    void setStaleAfterSeconds(long seconds){staleAfter=Duration.ofSeconds(Math.max(30,seconds));}
    public record Claim(UUID id,boolean created,String status,String messageId){}
    /** Returns the stored outcome for a previously used key without claiming anything; null when the key is unused. */
    public Claim existing(UUID key,UUID actor,UUID device,String action){
        validate(key,action);
        return tx.execute(status->read(key,actor,device,action));
    }
    public Claim begin(UUID key,UUID actor,UUID device,String action){
        validate(key,action);
        try{return tx.execute(status->{
            var existing=read(key,actor,device,action);if(existing!=null)return existing;
            var now=Timestamp.from(Instant.now());jdbc.update("INSERT INTO device_command_attempts(id,actor_id,device_id,action,status,created_at,updated_at) VALUES(:id,:actor,:device,:action,'SUBMITTING',:now,:now)",
                Map.of("id",key,"actor",actor,"device",device,"action",action,"now",now));
            return new Claim(key,true,"SUBMITTING","");
        });}catch(DataIntegrityViolationException concurrent){return tx.execute(status->{var existing=read(key,actor,device,action);if(existing==null)throw concurrent;return existing;});}
    }
    private static void validate(UUID key,String action){
        if(key==null)throw new BadRequestException("A valid Idempotency-Key header is required");
        if(!ACTIONS.contains(action))throw new BadRequestException("Invalid device action");
    }
    private Claim read(UUID key,UUID actor,UUID device,String action){
        var rows=jdbc.queryForList("SELECT * FROM device_command_attempts WHERE id=:id",Map.of("id",key));if(rows.isEmpty())return null;
        var row=rows.get(0);if(!actor.equals(row.get("actor_id"))||!device.equals(row.get("device_id"))||!action.equals(row.get("action")))throw new BadRequestException("Idempotency key belongs to a different operation");
        return new Claim(key,false,(String)row.get("status"),Objects.toString(row.get("message_id"),""));
    }
    /** Only a SUBMITTING claim can receive an outcome; a late result never overwrites a recovered or rejected attempt. */
    public boolean finish(UUID key,String status,String message){
        if(!OUTCOMES.contains(status))throw new IllegalArgumentException("Invalid submission status");
        Integer updated=tx.execute(transaction->jdbc.update("UPDATE device_command_attempts SET status=:status,message_id=:message,updated_at=:now WHERE id=:id AND status='SUBMITTING'",
            new MapSqlParameterSource("id",key).addValue("status",status).addValue("message",message).addValue("now",Timestamp.from(Instant.now()))));
        return updated!=null&&updated==1;
    }
    /**
     * Claims left in SUBMITTING by a crashed or stalled instance become UNCONFIRMED. The conditional update makes
     * concurrent sweepers on several instances safe; nothing is ever re-sent.
     */
    @Scheduled(initialDelayString="${trackpro.device-commands.recovery-initial-delay-ms:60000}",fixedDelayString="${trackpro.device-commands.recovery-interval-ms:60000}")
    public void recoverStale(){
        try{int moved=recoverStale(Instant.now().minus(staleAfter),200);if(moved>0)log.warn("Marked {} stalled device command submission(s) UNCONFIRMED",moved);}
        catch(RuntimeException unavailable){log.warn("Device command recovery unavailable ({})",unavailable.getClass().getSimpleName());}
    }
    public int recoverStale(Instant cutoff,int limit){
        Integer moved=tx.execute(status->{
            var ids=jdbc.queryForList("SELECT id FROM device_command_attempts WHERE status='SUBMITTING' AND updated_at<:cutoff ORDER BY updated_at,id LIMIT :limit",
                new MapSqlParameterSource("cutoff",Timestamp.from(cutoff)).addValue("limit",Math.max(1,Math.min(limit,1000))),UUID.class);
            int count=0;var now=Timestamp.from(Instant.now());
            for(UUID id:ids)count+=jdbc.update("UPDATE device_command_attempts SET status='UNCONFIRMED',updated_at=:now WHERE id=:id AND status='SUBMITTING' AND updated_at<:cutoff",
                new MapSqlParameterSource("id",id).addValue("now",now).addValue("cutoff",Timestamp.from(cutoff)));
            return count;
        });
        return moved==null?0:moved;
    }
}
