package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fresh emergency alarms reserve a short per-channel capture; only verified media proves delivery. */
@Service
public class VideoPanicEvidence {
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final RecorderCommandService commands;private final RecorderRecordingService recordings;private final ObjectMapper json;private final TransactionTemplate tx;private final AtomicBoolean running=new AtomicBoolean();
    @Value("${VIDEO_PANIC_EVIDENCE_ENABLED:false}") private boolean enabled;
    public VideoPanicEvidence(JdbcTemplate jdbc,RecorderIdentityService identities,RecorderCommandService commands,RecorderRecordingService recordings,ObjectMapper json,PlatformTransactionManager manager){this.jdbc=jdbc;this.identities=identities;this.commands=commands;this.recordings=recordings;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    private static Timestamp stamp(Instant value){return value==null?null:Timestamp.from(value);}
    private static Instant at(Object value){return VideoVendorService.at(value);}
    public int admit(RecorderIdentityService.Identity identity,UUID event,Instant captured,boolean historical){
        Instant now=Instant.now();if(historical||captured==null||captured.isBefore(now.minusSeconds(900))||captured.isAfter(now.plusSeconds(60)))return 0;
        return tx.execute(status->{jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",identity.device());identities.validate(identity);
            var alarm=jdbc.queryForList("SELECT e.event_time,v.organisation_id,v.clock_state FROM dashcam_events e JOIN video_event_details v ON v.event_id=e.id WHERE e.id=? AND e.device_id=? AND e.event_type='SOS'",event,identity.device());
            if(alarm.size()!=1||!identity.organisation().equals(alarm.get(0).get("organisation_id"))||captured.toEpochMilli()!=at(alarm.get(0).get("event_time")).toEpochMilli()||identity.boundary()!=null&&captured.isBefore(identity.boundary()))throw new IllegalArgumentException("Emergency evidence requires its current owned SOS event");
            if("UNKNOWN".equals(alarm.get(0).get("clock_state")))return 0;
            if(jdbc.queryForObject("SELECT count(*) FROM video_panic_evidence WHERE event_id=?",Integer.class,event)>0)return 0;
            if(jdbc.queryForObject("SELECT count(*) FROM video_panic_evidence WHERE device_id=? AND organisation_id=? AND created_at>?",Integer.class,identity.device(),identity.organisation(),stamp(now.minusSeconds(60)))>0)return 0;
            var channels=jdbc.queryForList("SELECT channel,position FROM video_camera_channels WHERE device_id=? AND organisation_id=? AND enabled=true ORDER BY CASE WHEN position='CABIN' THEN 0 ELSE 1 END,channel",identity.device(),identity.organisation());
            if(channels.isEmpty()){int configured=jdbc.queryForObject("SELECT count(*) FROM video_camera_channels WHERE device_id=? AND organisation_id=?",Integer.class,identity.device(),identity.organisation());if(configured>0)return 0;int maximum=jdbc.queryForObject("SELECT max_video_channels FROM video_recorders WHERE device_id=?",Integer.class,identity.device());var defaults=new ArrayList<Map<String,Object>>();for(int number=1;number<=Math.min(32,Math.max(1,maximum));number++)defaults.add(Map.of("channel",number,"position",number==2?"CABIN":"OTHER"));defaults.sort(Comparator.comparingInt(item->"CABIN".equals(item.get("position"))?0:1));channels=defaults;}
            Instant start=captured.minusSeconds(15);if(identity.boundary()!=null&&start.isBefore(identity.boundary()))start=identity.boundary();Instant end=captured.plusSeconds(15);int count=0;
            for(var channel:channels){if(count>=32)break;int number=((Number)channel.get("channel")).intValue();UUID id=UUID.nameUUIDFromBytes((event+":panic:"+number).getBytes(StandardCharsets.US_ASCII));jdbc.update("INSERT INTO video_panic_evidence(id,event_id,device_id,organisation_id,credential_version,ownership_boundary,channel,captured_at,start_at,end_at,deadline_at,next_attempt_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",id,event,identity.device(),identity.organisation(),identity.version(),stamp(identity.boundary()),number,stamp(captured),stamp(start),stamp(end),stamp(now.plusSeconds(7200)),stamp(end.plusMillis(1500L*count)));count++;}return count;
        });
    }
    public int admitVehicle(UUID gpsDevice,UUID organisation,Instant captured){
        if(gpsDevice==null||organisation==null||captured==null||captured.isBefore(Instant.now().minusSeconds(900))||captured.isAfter(Instant.now().plusSeconds(60)))return 0;
        var gps=jdbc.queryForList("SELECT organisation_id,data_visible_from,archived_at FROM devices WHERE id=?",gpsDevice);if(gps.size()!=1||!organisation.equals(gps.get(0).get("organisation_id"))||gps.get(0).get("archived_at")!=null||at(gps.get(0).get("data_visible_from"))!=null&&captured.isBefore(at(gps.get(0).get("data_visible_from"))))return 0;
        int count=0;for(var camera:jdbc.queryForList("SELECT id FROM devices WHERE gateway_device_id=? AND organisation_id=? AND lower(device_type)='dashcam' AND archived_at IS NULL ORDER BY id LIMIT 32",gpsDevice,organisation))try{count+=tx.execute(status->{
            UUID device=(UUID)camera.get("id");jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",device);var identity=identities.transport(device);identities.validate(identity);if(!identity.organisation().equals(organisation)||identity.boundary()!=null&&captured.isBefore(identity.boundary()))return 0;
            if(jdbc.queryForObject("SELECT count(*) FROM video_event_details v JOIN dashcam_events e ON e.id=v.event_id WHERE v.device_id=? AND v.organisation_id=? AND e.event_type='SOS' AND e.received_at>?",Integer.class,device,organisation,stamp(Instant.now().minusSeconds(60)))>0)return 0;
            UUID event=UUID.randomUUID();jdbc.update("INSERT INTO dashcam_events(id,device_id,event_time,received_at,event_type,severity,metadata) VALUES(?,?,?,CURRENT_TIMESTAMP,'SOS','CRITICAL',?)",event,device,stamp(captured),json.createObjectNode().put("source","linked_tracker_panic").put("trackingDeviceId",gpsDevice.toString()).toString());jdbc.update("INSERT INTO video_event_details(event_id,device_id,organisation_id,raw_time,clock_state) VALUES(?,?,?,?,'SOURCE')",event,device,organisation,stamp(captured));return admit(identity,event,captured,false);
        });}catch(RuntimeException unavailable){/* One uncommissioned camera cannot suppress the original tracking alarm or another camera. */}return count;
    }
    private Map<String,Object> claim(){return tx.execute(status->{var rows=jdbc.queryForList("SELECT * FROM video_panic_evidence WHERE state IN ('PENDING','RECEIVING') AND next_attempt_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP) ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED");if(rows.isEmpty())return null;var row=rows.get(0);UUID lease=UUID.randomUUID();jdbc.update("UPDATE video_panic_evidence SET lease_token=?,lease_until=? WHERE id=?",lease,stamp(Instant.now().plusSeconds(60)),row.get("id"));row.put("lease_token",lease);return row;});}
    private void finish(Map<String,Object> row,String state,String error,int seconds){jdbc.update("UPDATE video_panic_evidence SET state=?,last_error=?,next_attempt_at=?,lease_token=NULL,lease_until=NULL WHERE id=? AND lease_token=?",state,error,stamp(Instant.now().plusSeconds(seconds)),row.get("id"),row.get("lease_token"));}
    private int media(Map<String,Object> row,boolean playable){String type=playable?"AND m.kind='PLAYABLE' AND m.upload_state='STORED'":"AND m.id=f.media_id AND m.upload_state='STORED'";return jdbc.queryForObject("SELECT count(*) FROM video_panic_attempts a JOIN video_recording_files f ON f.request_id=a.request_id JOIN video_media m ON (m.id=f.media_id OR m.source_media_id=f.media_id) WHERE a.intent_id=? AND m.organisation_id=? AND m.device_id=? AND m.deleted_at IS NULL "+type,Integer.class,row.get("id"),row.get("organisation_id"),row.get("device_id"));}
    public boolean runOne(){var row=claim();if(row==null)return false;try{
        UUID device=(UUID)row.get("device_id");var identity=identities.transport(device);if(!identity.organisation().equals(row.get("organisation_id"))||identity.version()!=((Number)row.get("credential_version")).longValue()||!Objects.equals(identity.boundary(),at(row.get("ownership_boundary")))){finish(row,"CANCELLED","Recorder ownership or credentials changed",0);return true;}identities.validate(identity);
        if(media(row,true)>0){finish(row,"READY",null,0);return true;}
        if(!at(row.get("deadline_at")).isAfter(Instant.now())){boolean original=media(row,false)>0;finish(row,original?"REVIEW":"NO_MEDIA",original?"Original retained; verified playable evidence is unavailable":"No verified emergency video received within two hours",0);return true;}
        if(media(row,false)>0){finish(row,"RECEIVING","Original retained; waiting for verified playable evidence",30);return true;}
        int attempts=((Number)row.get("attempts")).intValue();if(!commands.connected(device)){finish(row,"PENDING","Recorder disconnected; capture will retry before its deadline",30);return true;}
        if(attempts>=3){finish(row,"RECEIVING",null,30);return true;}
        int number=attempts+1;UUID request=UUID.nameUUIDFromBytes((row.get("id")+":attempt:"+number).getBytes(StandardCharsets.US_ASCII));
        tx.executeWithoutResult(status->{if(jdbc.update("UPDATE video_panic_evidence SET attempts=? WHERE id=? AND lease_token=?",number,row.get("id"),row.get("lease_token"))!=1)throw new IllegalStateException("Emergency capture lease changed");if(jdbc.queryForObject("SELECT count(*) FROM video_panic_attempts WHERE intent_id=? AND attempt=?",Integer.class,row.get("id"),number)==0)jdbc.update("INSERT INTO video_panic_attempts(intent_id,attempt,request_id) VALUES(?,?,?)",row.get("id"),number,request);});
        var arguments=json.createObjectNode().put("channel",((Number)row.get("channel")).intValue()).put("startTime",at(row.get("start_at")).toString()).put("endTime",at(row.get("end_at")).toString()).put("mediaType",2).put("streamType",1).put("storageType",0).put("maxBytes",100L*1024*1024);
        recordings.requestSystem(identity,request,arguments,(UUID)row.get("event_id"),"CRITICAL",at(row.get("captured_at")));finish(row,"RECEIVING",null,number==1?300:900);
    }catch(org.springframework.security.access.AccessDeniedException|com.trackpro.exception.NotFoundException revoked){finish(row,"CANCELLED","Emergency evidence permission revoked",0);}
    catch(Exception unavailable){finish(row,"PENDING",unavailable.getClass().getSimpleName(),30);}return true;}
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=90000,fixedDelay=1500) public void drain(){if(!enabled||!running.compareAndSet(false,true))return;try{runOne();}finally{running.set(false);}}
}
