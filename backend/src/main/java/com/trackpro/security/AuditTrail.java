package com.trackpro.security;

import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Bounded, structured metadata only. Never accepts request bodies, credentials or headers. */
@Service
public class AuditTrail {
    public enum Event { LOGIN_ACCEPTED,LOGIN_FAILED,REFRESH_REUSED,LOGOUT,DEVICE_CHANGE,REMOTE_COMMAND,ADMIN_ACTION,MAINTENANCE_CHANGE,PLATFORM_GRANTS_CHANGED,LICENCE_ISSUED,LICENCE_DELEGATED,LICENCE_ASSIGNED,LICENCE_RELEASED,LICENCE_RENEWED,LICENCE_REVOKED }
    private final JdbcTemplate jdbc;
    public AuditTrail(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void authentication(Event event,UUID account){append(event,account,account,"{}");}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void action(Event event,UUID actor,UUID subject,int status,String operation){
        if(!operation.matches("[A-Za-z0-9_$#]{1,180}"))throw new IllegalArgumentException("Invalid audit operation");
        append(event,actor,subject,"{\"httpStatus\":"+status+",\"operation\":\""+operation+"\"}");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void grantsChanged(UUID actor,UUID subject,java.util.List<com.trackpro.model.PlatformAdminGrant> before,java.util.List<com.trackpro.model.PlatformAdminGrant> after){
        try{
            var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
            append(Event.PLATFORM_GRANTS_CHANGED,actor,subject,mapper.writeValueAsString(java.util.Map.of("before",grantMetadata(before),"after",grantMetadata(after))));
        }catch(com.fasterxml.jackson.core.JsonProcessingException impossible){throw new IllegalStateException("Could not encode grant audit metadata");}
    }
    private static java.util.List<java.util.Map<String,Object>> grantMetadata(java.util.List<com.trackpro.model.PlatformAdminGrant> rows){
        if(rows.size()>1000)throw new IllegalStateException("Grant audit exceeds safety limit");
        return rows.stream().map(row->java.util.Map.<String,Object>of("capability",row.getCapability().name(),"platformWide",row.isPlatformWide(),"accountId",row.getOrganisationId()==null?"":row.getOrganisationId().toString())).toList();
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void licence(Event event,UUID actor,UUID subject,UUID account,UUID related,int quantity){
        if(!event.name().startsWith("LICENCE_")||quantity<0||quantity>1000)throw new IllegalArgumentException("Invalid licence audit event");
        append(event,actor,subject,"{\"accountId\":\""+account+"\",\"relatedId\":\""+related+"\",\"quantity\":"+quantity+"}");
    }
    private void append(Event event,UUID actor,UUID subject,String details){
        jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,?,?,?,?,?)",
                UUID.randomUUID(),event.name(),actor,subject,java.sql.Timestamp.from(Instant.now()),details);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void licencePolicy(UUID actor,UUID account,int grace,boolean automatic,int lead){
        append(Event.ADMIN_ACTION,actor,account,"{\"operation\":\"LICENCE_POLICY\",\"graceDays\":"+grace+",\"autoRenew\":"+automatic+",\"leadDays\":"+lead+"}");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void maintenance(UUID actor,UUID record,UUID account,String operation){
        if(!java.util.Set.of("CREATE","UPDATE","DELETE").contains(operation))throw new IllegalArgumentException("Invalid maintenance operation");
        append(Event.MAINTENANCE_CHANGE,actor,record,"{\"operation\":\""+operation+"\",\"accountId\":\""+(account==null?"":account)+"\"}");
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void account(UUID actor,UUID id,UUID parent,String operation,String status){
        if(!java.util.Set.of("CREATE","UPDATE","DELETE").contains(operation)||!java.util.Set.of("Active","Trial","Suspended","Churned").contains(status))throw new IllegalArgumentException("Invalid account audit metadata");
        append(Event.ADMIN_ACTION,actor,id,"{\"operation\":\"ACCOUNT_"+operation+"\",\"parentId\":\""+(parent==null?"":parent)+"\",\"status\":\""+status+"\"}");
    }
}
