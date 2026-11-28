package com.trackpro.video;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trackpro.exception.*;
import com.trackpro.mettax.MettaFiles;
import com.trackpro.security.PlatformCapability;
import com.trackpro.service.SqlInstant;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** One expiring receive-only FTP credential per admitted command; receipts and quotas survive reconnects. */
@Service
public class RecorderRecordingService {
    public record Grant(UUID id,RecorderIdentityService.Identity identity){}
    public record Allowance(UUID request,UUID media,String name,UUID lease,long limit){}
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final RecorderCommandService commands;private final RecorderProperties properties;private final MettaFiles files;private final VideoMediaCatalogue catalogue;private final TransactionTemplate tx;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.beans.factory.ObjectProvider<RecorderFtpServer> ftp;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private VideoCommandClock commandClock;
    public RecorderRecordingService(JdbcTemplate jdbc,RecorderIdentityService identities,RecorderCommandService commands,RecorderProperties properties,MettaFiles files,VideoMediaCatalogue catalogue,PlatformTransactionManager manager){this.jdbc=jdbc;this.identities=identities;this.commands=commands;this.properties=properties;this.files=files;this.catalogue=catalogue;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    public RecorderCommandService.Result request(UUID device,UUID request,JsonNode filter){
        return request(identities.require(device,PlatformCapability.DEVICE_MANAGE),request,filter,com.trackpro.security.CurrentUser.userId(),null,null,null);
    }
    public RecorderCommandService.Result resource(UUID device,UUID request,UUID resource){
        var identity=identities.require(device,PlatformCapability.DEVICE_MANAGE);var rows=jdbc.queryForList("SELECT r.* FROM video_recording_resources r JOIN video_recorder_commands c ON c.id=r.command_id WHERE r.id=? AND c.device_id=? AND c.organisation_id=? AND c.credential_version=? AND c.message_id=37381 AND c.status='COMPLETED'",resource,device,identity.organisation(),identity.version());if(rows.size()!=1)throw new NotFoundException("Choose a recording from a completed resource list");var row=rows.get(0);Instant start=SqlInstant.read(row.get("start_at")),end=SqlInstant.read(row.get("end_at"));if(identity.boundary()!=null&&start.isBefore(identity.boundary()))throw new NotFoundException("Recording predates the vehicle's account assignment");long reported=((Number)row.get("size_bytes")).longValue();if(reported>1000L*1024*1024)throw new BadRequestException("Choose a shorter recording window; the resource exceeds the retrieval limit");long max=Math.min(1024L*1024*1024,Math.max(65536,reported+reported/20+65536));
        var filter=new ObjectMapper().createObjectNode().put("channel",((Number)row.get("channel")).intValue()).put("startTime",start.toString()).put("endTime",end.toString()).put("mediaType",((Number)row.get("media_type")).intValue()).put("streamType",((Number)row.get("stream_type")).intValue()).put("storageType",((Number)row.get("storage_type")).intValue()).put("alarmMask","0000000000000000").put("conditions",0).put("maxBytes",max);return request(device,request,filter);
    }
    RecorderCommandService.Result requestSystem(RecorderIdentityService.Identity identity,UUID request,JsonNode filter,UUID event,String retention,Instant captured){identities.validate(identity);return request(identity,request,filter,null,event,retention,captured);}
    private RecorderCommandService.Result request(RecorderIdentityService.Identity identity,UUID request,JsonNode filter,UUID actor,UUID event,String retention,Instant captured){
        if(event!=null&&!Set.of("ALARM","CRITICAL").contains(retention))throw new BadRequestException("Choose a valid incident retention class");
        UUID device=identity.device();if(request==null||filter==null||!filter.isObject())throw new BadRequestException("Provide a request ID and recording filter");
        long max=filter.has("maxBytes")?RecorderProtocol.integer(filter,"maxBytes",1,1024L*1024*1024):256L*1024*1024;String password=identities.uploadPassword(identity,request);
        ObjectNode managed=filter.deepCopy();managed.remove("maxBytes");managed.put("host",properties.publicHost()).put("tcpPort",properties.ftpPort()).put("username",request.toString().replace("-","")).put("password",password).put("path","/requests/"+request);
        JsonNode prepared;try{prepared=commandClock==null?managed:commandClock.prepare(device,managed);RecorderProtocol.encode("upload",prepared);}catch(java.time.DateTimeException invalid){throw new BadRequestException("Choose valid recording times");}
        if(identity.boundary()!=null){var start=VideoCommandClock.platformTime(prepared,"startTime",java.time.ZoneOffset.UTC);if(start==null||start.isBefore(identity.boundary()))throw new BadRequestException("Recordings must start after the vehicle's account assignment");}
        if(!commands.connected(device))throw new BadRequestException("Recorder is disconnected");
        tx.executeWithoutResult(status->{
            jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",device);identities.validate(identity);
            var previous=jdbc.queryForList("SELECT * FROM video_recording_requests WHERE id=?",request);
            if(previous.isEmpty()){
                if(actor!=null&&jdbc.queryForObject("SELECT count(*) FROM video_recording_requests WHERE device_id=? AND expires_at>CURRENT_TIMESTAMP AND status IN ('PENDING','RECEIVING')",Integer.class,device)>=4)throw new BadRequestException("This recorder already has four active recording requests");
                jdbc.update("INSERT INTO video_recording_requests(id,device_id,organisation_id,credential_version,password_hash,expires_at,max_bytes) VALUES(?,?,?,?,?,?,?)",request,device,identity.organisation(),identity.version(),hash(password),Timestamp.from(Instant.now().plusSeconds(1800)),max);
            }else{var old=previous.get(0);if(!device.equals(old.get("device_id"))||!identity.organisation().equals(old.get("organisation_id"))||identity.version()!=((Number)old.get("credential_version")).longValue()||max!=((Number)old.get("max_bytes")).longValue())throw new BadRequestException("Recording request ID was already used");}
        });
        if(event!=null){if(!Set.of("ALARM","CRITICAL").contains(retention))throw new BadRequestException("Choose a valid incident retention class");jdbc.update("UPDATE video_recording_requests SET event_id=?,retention_class=?,captured_at=? WHERE id=?",event,retention,captured==null?null:Timestamp.from(captured),request);}
        try{var result=commands.recording(identity,managed,request,actor);jdbc.update("UPDATE video_recording_requests SET command_id=? WHERE id=?",result.id(),request);return result;}catch(RuntimeException failed){jdbc.update("UPDATE video_recording_requests SET status='FAILED' WHERE id=? AND command_id IS NULL",request);throw failed;}
    }
    public Grant authorize(String user,String password){
        if(user==null||!user.matches("[a-f0-9]{32}")||password==null||!password.matches("[a-f0-9]{48}"))throw new IllegalArgumentException("Recording authentication refused");
        UUID id=UUID.fromString(user.substring(0,8)+"-"+user.substring(8,12)+"-"+user.substring(12,16)+"-"+user.substring(16,20)+"-"+user.substring(20));
        var rows=jdbc.queryForList("SELECT * FROM video_recording_requests WHERE id=?",id);if(rows.isEmpty())throw new IllegalArgumentException("Unrequested recording upload");var row=rows.get(0);
        if(!MessageDigest.isEqual(hash(password).getBytes(StandardCharsets.US_ASCII),((String)row.get("password_hash")).getBytes(StandardCharsets.US_ASCII)))throw new IllegalArgumentException("Recording authentication refused");
        var grant=new Grant(id,identities.transport((UUID)row.get("device_id")));validate(grant);return grant;
    }
    public void validate(Grant grant){
        identities.validate(grant.identity());var row=jdbc.queryForMap("SELECT * FROM video_recording_requests WHERE id=?",grant.id());
        if(!grant.identity().device().equals(row.get("device_id"))||!grant.identity().organisation().equals(row.get("organisation_id"))||grant.identity().version()!=((Number)row.get("credential_version")).longValue()||!SqlInstant.read(row.get("expires_at")).isAfter(Instant.now())||Set.of("PAUSED","CANCELLED","EXPIRED","FAILED").contains(row.get("status")))throw new IllegalArgumentException("Recording request expired, paused or revoked");
    }
    public Allowance open(Grant grant,String name){
        if(name==null||name.isBlank()||name.equals(".")||name.equals("..")||name.contains("/")||name.contains("\\")||name.indexOf('\0')>=0||name.getBytes(com.trackpro.mettax.MettaCodec.GBK).length>50)throw new IllegalArgumentException("Invalid recording filename");
        return tx.execute(status->{
            var request=jdbc.queryForMap("SELECT * FROM video_recording_requests WHERE id=? FOR UPDATE",grant.id());validate(grant);
            if(request.get("active_upload")!=null&&request.get("lease_until")!=null&&SqlInstant.read(request.get("lease_until")).isAfter(Instant.now()))throw new IllegalArgumentException("Recording request already receiving");
            var known=jdbc.queryForList("SELECT * FROM video_recording_files WHERE request_id=? AND name=?",grant.id(),name);
            if(known.isEmpty()){
                if(request.get("status").equals("COMPLETED")||jdbc.queryForObject("SELECT count(*) FROM video_recording_files WHERE request_id=?",Integer.class,grant.id())>=32)throw new IllegalArgumentException("Recording file allowance exhausted");
                UUID media=UUID.randomUUID();jdbc.update("INSERT INTO video_recording_files(request_id,name,media_id) VALUES(?,?,?)",grant.id(),name,media);known=jdbc.queryForList("SELECT * FROM video_recording_files WHERE request_id=? AND name=?",grant.id(),name);
            }
            var file=known.get(0);long remaining=((Number)request.get("max_bytes")).longValue()-((Number)request.get("received_bytes")).longValue();long limit=file.get("state").equals("RECEIVED")?((Number)file.get("size_bytes")).longValue():Math.min(remaining,100L*1024*1024);if(limit<1)throw new IllegalArgumentException("Recording byte allowance exhausted");
            UUID lease=UUID.randomUUID();jdbc.update("UPDATE video_recording_requests SET active_upload=?,lease_until=? WHERE id=?",lease,Timestamp.from(Instant.now().plusSeconds(300)),grant.id());
            jdbc.update("UPDATE video_recording_files SET state='RECEIVING' WHERE request_id=? AND name=? AND state='PENDING'",grant.id(),name);
            return new Allowance(grant.id(),(UUID)file.get("media_id"),name,lease,limit);
        });
    }
    public void renew(Grant grant,Allowance allowance){validate(grant);if(jdbc.update("UPDATE video_recording_requests SET lease_until=? WHERE id=? AND active_upload=?",Timestamp.from(Instant.now().plusSeconds(300)),grant.id(),allowance.lease())!=1)throw new IllegalArgumentException("Recording lease changed");}
    public UUID complete(Grant grant,Allowance allowance,Path spool)throws java.io.IOException{
        long size=Files.size(spool);if(size<1||size>allowance.limit())throw new IllegalArgumentException("Recording exceeds its byte allowance");String sha=VideoStorage.sha256(spool);
        boolean received=Boolean.TRUE.equals(tx.execute(status->{
            jdbc.queryForList("SELECT id FROM video_recording_requests WHERE id=? FOR UPDATE",grant.id());renew(grant,allowance);
            var file=jdbc.queryForMap("SELECT * FROM video_recording_files WHERE request_id=? AND name=? FOR UPDATE",grant.id(),allowance.name());
            if(file.get("sha256")!=null&&(!sha.equals(file.get("sha256"))||size!=((Number)file.get("size_bytes")).longValue()))throw new IllegalArgumentException("Retransmitted recording changed");
            jdbc.update("UPDATE video_recording_files SET sha256=?,size_bytes=? WHERE request_id=? AND name=?",sha,size,grant.id(),allowance.name());return file.get("state").equals("RECEIVED");
        }));
        if(!received){
            var media=catalogue.find(allowance.media());boolean cloud=media.isPresent()&&media.get().state().equals("STORED")&&sha.equals(media.get().sha256())&&size==media.get().bytes();
            if(Files.isRegularFile(files.path(grant.identity().device(),allowance.media()))){if(!sha.equals(VideoStorage.sha256(files.path(grant.identity().device(),allowance.media()))))throw new IllegalArgumentException("Existing recording differs");}
            else if(!cloud)files.storeSpool(grant.identity().device(),allowance.media(),spool,allowance.name(),grant.identity().organisation(),grant.identity().boundary());
        }
        tx.executeWithoutResult(status->{
            jdbc.queryForList("SELECT id FROM video_recording_requests WHERE id=? FOR UPDATE",grant.id());renew(grant,allowance);
            int first=jdbc.update("UPDATE video_recording_files SET state='RECEIVED' WHERE request_id=? AND name=? AND state<>'RECEIVED'",grant.id(),allowance.name());
            if(first==1)jdbc.update("UPDATE video_recording_requests SET received_bytes=received_bytes+?,received_files=received_files+1 WHERE id=?",size,grant.id());
            jdbc.update("UPDATE video_recording_requests SET active_upload=NULL,lease_until=NULL,status=CASE WHEN received_bytes>=max_bytes OR received_files>=32 THEN 'COMPLETED' ELSE 'RECEIVING' END WHERE id=? AND active_upload=?",grant.id(),allowance.lease());
        });return allowance.media();
    }
    public void release(Allowance allowance){if(allowance!=null)jdbc.update("UPDATE video_recording_requests SET active_upload=NULL,lease_until=NULL WHERE id=? AND active_upload=?",allowance.request(),allowance.lease());}
    public record ControlResult(UUID requestId,String receiverState,RecorderCommandService.Result command){}
    public ControlResult control(UUID device,UUID request,UUID operation,int action){
        if(operation==null||action<0||action>2)throw new BadRequestException("Choose pause, resume or cancel with a new operation ID");var identity=identities.require(device,PlatformCapability.DEVICE_MANAGE);
        var rows=jdbc.queryForList("SELECT r.*,c.sequence FROM video_recording_requests r LEFT JOIN video_recorder_commands c ON c.id=r.command_id WHERE r.id=?",request);
        if(rows.isEmpty()||!device.equals(rows.get(0).get("device_id"))||!identity.organisation().equals(rows.get(0).get("organisation_id"))||identity.version()!=((Number)rows.get(0).get("credential_version")).longValue())throw new NotFoundException("Recording request not found");
        var row=rows.get(0);if(action!=2&&(Set.of("CANCELLED","EXPIRED","FAILED").contains(row.get("status"))||!SqlInstant.read(row.get("expires_at")).isAfter(Instant.now())))throw new BadRequestException("Recording request cannot resume after expiry or cancellation");
        RecorderCommandService.Result result=null;
        if(commands.connected(device)&&row.get("sequence")!=null){var args=new com.fasterxml.jackson.databind.node.ObjectNode(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance).put("responseSequence",((Number)row.get("sequence")).intValue()).put("control",action);result=commands.recordingControl(identity,args,operation,com.trackpro.security.CurrentUser.userId());}
        String state=action==0?"PAUSED":action==1?"PENDING":"CANCELLED";jdbc.update("UPDATE video_recording_requests SET status=? WHERE id=?",state,request);
        if(action!=1&&ftp!=null){var server=ftp.getIfAvailable();if(server!=null)server.abortRequest(request);}
        jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_RECORDING_CONTROL',?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),com.trackpro.security.CurrentUser.userId(),device,"{\"request\":\""+request+"\",\"action\":"+action+"}");
        return new ControlResult(request,state,result);
    }
}
