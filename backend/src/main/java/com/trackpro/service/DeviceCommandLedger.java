package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** A durable at-most-once submission claim. Ambiguous engine controls are never replayed automatically. */
@Service
public class DeviceCommandLedger {
    private final NamedParameterJdbcTemplate jdbc;private final TransactionTemplate tx;
    public DeviceCommandLedger(NamedParameterJdbcTemplate jdbc,PlatformTransactionManager manager){this.jdbc=jdbc;tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setTimeout(10);}
    public record Claim(UUID id,boolean created,String status,String messageId){}
    public Claim begin(UUID key,UUID actor,UUID device,String action){
        if(!Set.of("IMMOBILISE","MOBILISE").contains(action))throw new BadRequestException("Invalid device action");
        try{return tx.execute(status->{
            var existing=read(key,actor,device,action);if(existing!=null)return existing;
            var now=Timestamp.from(Instant.now());jdbc.update("INSERT INTO device_command_attempts(id,actor_id,device_id,action,status,created_at,updated_at) VALUES(:id,:actor,:device,:action,'SUBMITTING',:now,:now)",
                Map.of("id",key,"actor",actor,"device",device,"action",action,"now",now));
            return new Claim(key,true,"SUBMITTING","");
        });}catch(DataIntegrityViolationException concurrent){return tx.execute(status->{var existing=read(key,actor,device,action);if(existing==null)throw concurrent;return existing;});}
    }
    private Claim read(UUID key,UUID actor,UUID device,String action){
        var rows=jdbc.queryForList("SELECT * FROM device_command_attempts WHERE id=:id",Map.of("id",key));if(rows.isEmpty())return null;
        var row=rows.get(0);if(!actor.equals(row.get("actor_id"))||!device.equals(row.get("device_id"))||!action.equals(row.get("action")))throw new BadRequestException("Idempotency key belongs to a different operation");
        return new Claim(key,false,(String)row.get("status"),Objects.toString(row.get("message_id"),""));
    }
    public void finish(UUID key,String status,String message){
        if(!Set.of("SENT","PENDING","DELIVERED","FAILED","UNCONFIRMED").contains(status))throw new IllegalArgumentException("Invalid submission status");
        tx.executeWithoutResult(transaction->jdbc.update("UPDATE device_command_attempts SET status=:status,message_id=:message,updated_at=:now WHERE id=:id AND status='SUBMITTING'",
            new MapSqlParameterSource("id",key).addValue("status",status).addValue("message",message).addValue("now",Timestamp.from(Instant.now()))));
    }
}
