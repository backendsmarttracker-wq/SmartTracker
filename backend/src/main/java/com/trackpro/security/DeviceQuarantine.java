package com.trackpro.security;

import com.trackpro.exception.*;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.*;
import java.time.*;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Unknown identities never become fleet devices or tenant telemetry automatically. */
@Service
public class DeviceQuarantine {
    public record Pending(UUID id,String imei,String state,Instant firstSeenAt,Instant lastSeenAt){}
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final DeviceRepository devices;
    private final OrganisationRepository organisations;
    private final UserRepository users;
    private final TransactionTemplate transaction;
    private final Environment environment;
    private final com.trackpro.service.FleetCapacity capacity;
    public DeviceQuarantine(JdbcTemplate jdbc,StringRedisTemplate redis,DeviceRepository devices,OrganisationRepository organisations,UserRepository users,PlatformTransactionManager manager,Environment environment,com.trackpro.service.FleetCapacity capacity){
        this.jdbc=jdbc;this.redis=redis;this.devices=devices;this.organisations=organisations;this.users=users;this.environment=environment;this.capacity=capacity;
        this.transaction=new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setTimeout(5);
    }
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void initialisePreviewGate(){
        if(Set.of(environment.getActiveProfiles()).contains("local-preview")&&environment.getProperty("spring.datasource.url","").startsWith("jdbc:h2:"))
            jdbc.update("INSERT INTO device_quarantine_gate(id) SELECT 1 WHERE NOT EXISTS(SELECT 1 FROM device_quarantine_gate WHERE id=1)");
    }
    public void observe(String imei){
        if(imei==null||!imei.matches("[A-Za-z0-9_-]{6,32}")||!environment.getProperty("TRACKPRO_QUARANTINE_ENABLED",Boolean.class,true))return;
        try {
            if(!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("quarantine:seen:"+TokenHasher.sha256Hex(imei),"1",Duration.ofMinutes(1))))return;
            Long count=redis.execute(AuthAbuseGuard.WINDOW,List.of("quarantine:creation-budget"));
            if(count==null||count>100)return;
            transaction.executeWithoutResult(status->{
                jdbc.queryForObject("SELECT id FROM device_quarantine_gate WHERE id=1 FOR UPDATE",Integer.class);
                Instant now=Instant.now();
                int updated=jdbc.update("UPDATE device_quarantine SET last_seen_at=? WHERE imei=? AND state='PENDING'",java.sql.Timestamp.from(now),imei);
                if(updated>0||Boolean.TRUE.equals(jdbc.queryForObject("SELECT count(*)>0 FROM device_quarantine WHERE imei=?",Boolean.class,imei)))return;
                if(jdbc.queryForObject("SELECT count(*) FROM device_quarantine WHERE state='PENDING'",Long.class)>=1000)return;
                jdbc.update("INSERT INTO device_quarantine(id,imei,state,first_seen_at,last_seen_at) VALUES(?,?,'PENDING',?,?)",UUID.randomUUID(),imei,java.sql.Timestamp.from(now),java.sql.Timestamp.from(now));
            });
        }catch(org.springframework.dao.DataAccessException|org.springframework.transaction.TransactionException unavailable){
            // Fail closed: drop unknown traffic while infrastructure is unavailable. Never create a fleet record.
        }
    }
    public List<Pending> pending(int limit){
        root();int bounded=Math.max(1,Math.min(limit,100));
        return jdbc.query("SELECT id,imei,state,first_seen_at,last_seen_at FROM device_quarantine WHERE state='PENDING' ORDER BY first_seen_at,id LIMIT ?",
                (row,index)->new Pending(row.getObject("id",UUID.class),row.getString("imei"),row.getString("state"),row.getTimestamp("first_seen_at").toInstant(),row.getTimestamp("last_seen_at").toInstant()),bounded);
    }
    public UUID approve(UUID id,String confirmation,UUID organisationId,UUID ownerId,String name,String note){
        root();validateNote(note);
        if(organisationId==null||name==null||name.isBlank()||name.length()>120)throw new BadRequestException("Organisation and device name are required");
        return transaction.execute(status->{
            String imei=pendingImei(id);
            if(!imei.equals(confirmation))throw new BadRequestException("Confirm the exact device identity");
            if(devices.existsByImei(imei))throw new BadRequestException("Device already registered; review the existing device");
            var organisation=organisations.findById(organisationId).orElseThrow(()->new NotFoundException("Organisation not found"));
            var owner=ownerId==null?null:users.findById(ownerId).orElseThrow(()->new NotFoundException("User not found"));
            if(owner!=null&&(owner.getOrganisation()==null||!organisationId.equals(owner.getOrganisation().getId())))throw new BadRequestException("Owner must belong to the selected organisation");
            var device=new DeviceEntity();device.setImei(imei);device.setName(name.trim());device.setOrganisation(organisation);device.setOwner(owner);device.setStatus("Assigned");
            if(owner!=null)device.getAssignedUsers().add(owner);
            capacity.check(null,organisationId,device.getDeviceType(),null,1);
            var saved=devices.saveAndFlush(device);
            review(id,"APPROVED",saved.getId(),note);return saved.getId();
        });
    }
    public void reject(UUID id,String note){root();validateNote(note);transaction.executeWithoutResult(status->{pendingImei(id);review(id,"REJECTED",null,note);});}
    private String pendingImei(UUID id){
        var found=jdbc.queryForList("SELECT imei,state FROM device_quarantine WHERE id=? FOR UPDATE",id);
        if(found.isEmpty())throw new NotFoundException("Pending device not found");
        if(!"PENDING".equals(found.get(0).get("state")))throw new BadRequestException("Device has already been reviewed");
        return (String)found.get(0).get("imei");
    }
    private void review(UUID id,String state,UUID device,String note){jdbc.update("UPDATE device_quarantine SET state=?,device_id=?,reviewed_by=?,reviewed_at=?,review_note=? WHERE id=?",state,device,CurrentUser.userId(),java.sql.Timestamp.from(Instant.now()),note.trim(),id);}
    private static void validateNote(String note){if(note==null||note.trim().length()<10||note.length()>1000)throw new BadRequestException("Provide a verification or rejection note between 10 and 1000 characters");}
    private static void root(){if(!CurrentUser.isRoot())throw new org.springframework.security.access.AccessDeniedException("Super administrator required");}
}
