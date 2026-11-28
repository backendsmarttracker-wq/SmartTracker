package com.trackpro.video;

import com.trackpro.service.SqlInstant;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The alarm transaction owns durable intent; downlink and retries happen after that transaction commits. */
@Service
public class VideoEvidenceRequests {
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final RecorderCommandService commands;private final RecorderProperties properties;private final TransactionTemplate tx;
    private record Claim(UUID id,UUID device,UUID command,String identifier,long version,UUID organisation,int stage,Instant created,Instant deadline,UUID lease){}
    public VideoEvidenceRequests(JdbcTemplate jdbc,RecorderIdentityService identities,RecorderCommandService commands,RecorderProperties properties,PlatformTransactionManager manager){this.jdbc=jdbc;this.identities=identities;this.commands=commands;this.properties=properties;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    @org.springframework.transaction.annotation.Transactional
    public UUID prepare(UUID device,UUID event,String identifier){
        if(event==null||identifier==null||!identifier.matches("[a-fA-F0-9]{32}"))throw new IllegalArgumentException("Evidence requires an alarm identity");
        int count=Integer.parseInt(identifier.substring(28,30),16);if(count<1)throw new IllegalArgumentException("Alarm advertised no attachments");
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",device);var identity=identities.transport(device);identities.validate(identity);
        var events=jdbc.queryForList("SELECT event_time,event_type,severity FROM dashcam_events WHERE id=? AND device_id=?",event,device);if(events.size()!=1)throw new IllegalArgumentException("Alarm event was not recorded");
        Instant captured=SqlInstant.read(events.get(0).get("event_time"));if(identity.boundary()!=null&&captured.isBefore(identity.boundary()))throw new IllegalArgumentException("Alarm predates the vehicle's current account assignment");
        var previous=jdbc.queryForList("SELECT id FROM video_evidence_requests WHERE device_id=? AND credential_version=? AND identifier_hex=?",device,identity.version(),identifier.toLowerCase(Locale.ROOT));if(!previous.isEmpty())return (UUID)previous.get(0).get("id");
        UUID id=UUID.randomUUID(),command=UUID.randomUUID();String type=String.valueOf(events.get(0).get("event_type")),severity=String.valueOf(events.get(0).get("severity"));String retention=Set.of("ACTIVE_SNAPSHOT","AUTOMATIC_SNAPSHOT","DRIVER_CHANGE","ROAD_SIGN_RECOGNITION").contains(type)?"ROUTINE":Set.of("SOS","CRASH","ROLLOVER","COLLISION","FORWARD_COLLISION").contains(type)||"CRITICAL".equals(severity)?"CRITICAL":"ALARM";
        jdbc.update("INSERT INTO video_evidence_requests(id,event_id,organisation_id,device_id,credential_version,command_id,identifier_hex,expected_files,retention_class,captured_at,deadline_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",id,event,identity.organisation(),device,identity.version(),command,identifier.toLowerCase(Locale.ROOT),count,retention,Timestamp.from(captured),Timestamp.from(Instant.now().plusSeconds(7200)));return id;
    }
    private Claim claim(UUID selected){return tx.execute(status->{
        var parameters=new ArrayList<Object>();String selector=selected==null?"":" AND id=?";if(selected!=null)parameters.add(selected);
        var rows=jdbc.queryForList("SELECT * FROM video_evidence_requests WHERE state IN ('WAITING','RECEIVING','PARTIAL','NO_MEDIA') AND retry_stage<4 AND next_attempt_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP)"+selector+" ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED",parameters.toArray());if(rows.isEmpty())return null;var row=rows.get(0);UUID id=(UUID)row.get("id"),lease=UUID.randomUUID();
        jdbc.update("UPDATE video_evidence_requests SET lease_token=?,lease_until=? WHERE id=?",lease,Timestamp.from(Instant.now().plusSeconds(120)),id);
        return new Claim(id,(UUID)row.get("device_id"),(UUID)row.get("command_id"),(String)row.get("identifier_hex"),((Number)row.get("credential_version")).longValue(),(UUID)row.get("organisation_id"),((Number)row.get("retry_stage")).intValue(),SqlInstant.read(row.get("created_at")),SqlInstant.read(row.get("deadline_at")),lease);
    });}
    public void dispatch(UUID id){if(!properties.enabled())return;Claim claim=claim(id);if(claim!=null)deliver(claim);}
    private void deliver(Claim claim){
        try{
            var identity=identities.transport(claim.device());if(identity==null||identity.version()!=claim.version()||!identity.organisation().equals(claim.organisation())){finish(claim,"CANCELLED",4,Instant.now(),"Recorder ownership changed");return;}
            identities.validate(identity);var counts=counts(claim.command());int expected=jdbc.queryForObject("SELECT expected_files FROM video_evidence_requests WHERE id=?",Integer.class,claim.id());
            if(counts[0]>=expected){finish(claim,counts[1]>=expected?"READY":"RECEIVING",4,claim.deadline().plusSeconds(1800),null);return;}
            if(!claim.deadline().plusSeconds(1800).isAfter(Instant.now())){finish(claim,counts[0]==0?"NO_MEDIA":"PARTIAL",4,Instant.now(),"Recorder media admission expired");return;}
            commands.deliverEvidence(identity,claim.command(),claim.identifier());int stage=claim.stage()+1;
            Instant next=switch(stage){case 1->claim.created().plusSeconds(600);case 2->claim.created().plusSeconds(1800);case 3->claim.deadline();default->claim.deadline().plusSeconds(1800);};
            String state=claim.deadline().isAfter(Instant.now())?counts[0]==0?"WAITING":"RECEIVING":counts[0]==0?"NO_MEDIA":"PARTIAL";finish(claim,state,stage,next,null);
        }catch(org.springframework.security.access.AccessDeniedException denied){finish(claim,"CANCELLED",4,Instant.now(),"Recorder video access was revoked");}
        catch(RuntimeException unavailable){
            if(!claim.deadline().plusSeconds(1800).isAfter(Instant.now()))finish(claim,"NO_MEDIA",4,Instant.now(),"Recorder media admission expired");
            else finish(claim,claim.deadline().isAfter(Instant.now())?"WAITING":"NO_MEDIA",claim.stage(),Instant.now().plusSeconds(60),unavailable.getClass().getSimpleName());
        }
    }
    private void finish(Claim claim,String state,int stage,Instant next,String error){jdbc.update("UPDATE video_evidence_requests SET state=?,retry_stage=?,next_attempt_at=?,last_error=?,lease_token=NULL,lease_until=NULL,updated_at=CURRENT_TIMESTAMP WHERE id=? AND lease_token=?",state,stage,Timestamp.from(next),error,claim.id(),claim.lease());}
    private int[] counts(UUID command){
        var row=jdbc.queryForMap("SELECT count(*) AS received,coalesce(sum(CASE WHEN m.upload_state='STORED' AND m.deleted_at IS NULL THEN 1 ELSE 0 END),0) AS stored FROM video_attachment_files f LEFT JOIN video_media m ON m.id=f.media_id WHERE f.command_id=? AND f.state='RECEIVED'",command);
        return new int[]{((Number)row.get("received")).intValue(),((Number)row.get("stored")).intValue()};
    }
    private void refresh(){
        for(var row:jdbc.queryForList("SELECT * FROM video_evidence_requests WHERE state IN ('WAITING','RECEIVING','PARTIAL','NO_MEDIA') ORDER BY updated_at,id LIMIT 100")){
            int[] counts=counts((UUID)row.get("command_id"));int expected=((Number)row.get("expected_files")).intValue();Instant deadline=SqlInstant.read(row.get("deadline_at"));
            String state=counts[1]>=expected?"READY":counts[0]>=expected?"RECEIVING":deadline.isAfter(Instant.now())?counts[0]==0?"WAITING":"RECEIVING":counts[0]==0?"NO_MEDIA":"PARTIAL";
            jdbc.update("UPDATE video_evidence_requests SET state=?,retry_stage=CASE WHEN ? THEN 4 ELSE retry_stage END,updated_at=CURRENT_TIMESTAMP WHERE id=? AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP)",state,counts[0]>=expected,row.get("id"));
        }
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000,initialDelay=15000)
    public void drain(){if(!properties.enabled())return;refresh();for(int n=0;n<10;n++){var claim=claim(null);if(claim==null)break;deliver(claim);}}
}
