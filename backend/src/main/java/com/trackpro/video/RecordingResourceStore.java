package com.trackpro.video;

import com.fasterxml.jackson.databind.*;
import com.trackpro.security.PlatformCapability;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RecordingResourceStore {
    public record Outcome(String state,int total,int received,String error){}
    public record Item(UUID id,int channel,Instant start,Instant end,String alarmFlags,int mediaType,int streamType,int storageType,long size){}
    public record Page(UUID requestId,String state,int reportedTotal,int receivedTotal,List<Item> content){}
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final ObjectMapper json;private final TransactionTemplate tx;private final ZoneId zone;
    public RecordingResourceStore(JdbcTemplate jdbc,RecorderIdentityService identities,ObjectMapper json,PlatformTransactionManager manager,@Value("${trackpro.mettax.device-timezone:Africa/Lagos}") String zone){this.jdbc=jdbc;this.identities=identities;this.json=json;this.zone=ZoneId.of(zone);tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    private Instant time(JsonNode args,String field){return VideoCommandClock.platformTime(args,field,zone);}
    Outcome accept(RecorderIdentityService.Identity identity,byte[] body){
        var header=RecordingResources.decode(body,zone);
        return tx.execute(status->{
            identities.validate(identity);
            var commands=jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE device_id=? AND organisation_id=? AND credential_version=? AND sequence=? AND message_id=37381 AND status IN ('SENT','ACCEPTED') ORDER BY created_at DESC LIMIT 1 FOR UPDATE",identity.device(),identity.organisation(),identity.version(),header.sequence());
            if(commands.isEmpty())return null;var command=commands.get(0);UUID request=(UUID)command.get("id");
            JsonNode args;try{args=json.readTree((String)command.get("arguments"));}catch(java.io.IOException invalid){throw new IllegalArgumentException("Invalid stored recording query");}
            var snapshot=VideoCommandClock.stored(args,zone);var raw=RecordingResources.decode(body,snapshot.zone());
            var reply=new RecordingResources.Reply(raw.sequence(),raw.total(),raw.resources().stream().map(item->new RecordingResources.Resource(item.channel(),snapshot.corrected(item.start()),snapshot.corrected(item.end()),item.alarmFlags(),item.mediaType(),item.streamType(),item.storageType(),item.bytes())).toList());
            int channel=args.path("channel").asInt(0);Instant start=time(args,"startTime"),end=time(args,"endTime");
            for(var item:reply.resources()){
                if(channel!=0&&item.channel()!=channel||identity.boundary()!=null&&item.start().isBefore(identity.boundary())||start!=null&&item.end().isBefore(start)||end!=null&&item.start().isAfter(end))return reject(request,"Recorder returned resources outside the permitted channel or time window");
            }
            int previousTotal=-1;try{if(command.get("response")!=null){var previous=json.readTree((String)command.get("response"));if(previous.has("reportedResources"))previousTotal=previous.path("reportedResources").asInt();}}catch(java.io.IOException ignored){}
            if(previousTotal>=0&&previousTotal!=reply.total())return reject(request,"Recorder changed the resource count during this query; request a fresh list");
            for(var item:reply.resources()){
                var existing=jdbc.queryForList("SELECT id FROM video_recording_resources WHERE command_id=? AND resource_key=?",request,item.key());
                if(existing.isEmpty())jdbc.update("INSERT INTO video_recording_resources(id,command_id,resource_key,channel,start_at,end_at,alarm_flags,media_type,stream_type,storage_type,size_bytes) VALUES(?,?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),request,item.key(),item.channel(),Timestamp.from(item.start()),Timestamp.from(item.end()),item.alarmFlags(),item.mediaType(),item.streamType(),item.storageType(),item.bytes());
                else jdbc.update("UPDATE video_recording_resources SET alarm_flags=?,size_bytes=?,received_at=CURRENT_TIMESTAMP WHERE id=?",item.alarmFlags(),item.bytes(),existing.get(0).get("id"));
            }
            int count=jdbc.queryForObject("SELECT count(*) FROM video_recording_resources WHERE command_id=?",Integer.class,request);
            if(count>reply.total()||count>10000)throw new IllegalArgumentException("Recording resource budget exceeded");
            String state=count==reply.total()?"COMPLETED":"ACCEPTED";var result=json.createObjectNode().put("reportedResources",reply.total()).put("receivedResources",count);
            jdbc.update("UPDATE video_recorder_commands SET status=?,response=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",state,result.toString(),request);
            return new Outcome(state,reply.total(),count,null);
        });
    }
    private Outcome reject(UUID request,String message){jdbc.update("UPDATE video_recorder_commands SET status='REJECTED',response=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",json.createObjectNode().put("error",message).toString(),request);return new Outcome("REJECTED",0,0,message);}
    public Page page(UUID device,UUID request,int limit,int offset){
        var identity=identities.require(device,PlatformCapability.DEVICE_READ);if(limit<1||limit>100||offset<0||offset>10000)throw new com.trackpro.exception.BadRequestException("Choose a recording page of at most 100 items");
        var commands=jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE id=? AND device_id=? AND organisation_id=? AND message_id=37381",request,device,identity.organisation());
        if(commands.isEmpty()||identity.boundary()!=null&&com.trackpro.service.SqlInstant.read(commands.get(0).get("created_at")).isBefore(identity.boundary()))throw new com.trackpro.exception.NotFoundException("Recording query not found");
        var command=commands.get(0);int total=0;try{if(command.get("response")!=null)total=json.readTree((String)command.get("response")).path("reportedResources").asInt();}catch(java.io.IOException ignored){}
        var items=jdbc.queryForList("SELECT * FROM video_recording_resources WHERE command_id=? ORDER BY start_at DESC,channel,id LIMIT ? OFFSET ?",request,limit,offset).stream().map(row->new Item((UUID)row.get("id"),((Number)row.get("channel")).intValue(),com.trackpro.service.SqlInstant.read(row.get("start_at")),com.trackpro.service.SqlInstant.read(row.get("end_at")),(String)row.get("alarm_flags"),((Number)row.get("media_type")).intValue(),((Number)row.get("stream_type")).intValue(),((Number)row.get("storage_type")).intValue(),((Number)row.get("size_bytes")).longValue())).toList();
        int received=jdbc.queryForObject("SELECT count(*) FROM video_recording_resources WHERE command_id=?",Integer.class,request);
        return new Page(request,(String)command.get("status"),total,received,items);
    }
}
