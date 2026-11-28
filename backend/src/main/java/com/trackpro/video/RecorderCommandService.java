package com.trackpro.video;

import com.fasterxml.jackson.databind.*;
import com.trackpro.exception.*;
import com.trackpro.mettax.*;
import com.trackpro.security.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RecorderCommandService {
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final MettaConnections connections;private final ObjectMapper json;private final TransactionTemplate tx;
    @org.springframework.beans.factory.annotation.Autowired private RecorderProperties properties;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private RecordingResourceStore resources;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<VideoRecorderSettings> settings;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private VideoCommandClock commandClock;
    @org.springframework.beans.factory.annotation.Value("${trackpro.mettax.device-timezone:Africa/Lagos}") private String deviceTimezone="Africa/Lagos";
    private record Downlink(long version,int protocolVersion,Instant expires,List<byte[]> packets){}
    private final Map<String,Downlink> downlinks=new java.util.concurrent.ConcurrentHashMap<>();
    public RecorderCommandService(JdbcTemplate jdbc,RecorderIdentityService identities,MettaConnections connections,ObjectMapper json,PlatformTransactionManager manager){this.jdbc=jdbc;this.identities=identities;this.connections=connections;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    public record Result(UUID id,String command,String status,int sequence,int messageId,String arguments,String response,Instant createdAt){}
    private static Result result(Map<String,Object> row){return new Result((UUID)row.get("id"),(String)row.get("command"),(String)row.get("status"),((Number)row.get("sequence")).intValue(),((Number)row.get("message_id")).intValue(),(String)row.get("arguments"),(String)row.get("response"),com.trackpro.service.SqlInstant.read(row.get("created_at")));}
    private static String fingerprint(String command,byte[] bytes){try{var digest=MessageDigest.getInstance("SHA-256");digest.update(command.getBytes(StandardCharsets.UTF_8));return HexFormat.of().formatHex(digest.digest(bytes));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static JsonNode canonical(JsonNode value){if(value.isObject()){var result=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();var keys=new TreeSet<String>();value.fieldNames().forEachRemaining(keys::add);for(String key:keys)if(!key.equals("_clock"))result.set(key,canonical(value.get(key)));return result;}if(value.isArray()){var result=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();value.forEach(item->result.add(canonical(item)));return result;}return value;}
    public Result send(UUID device,String command,JsonNode args,UUID request){
        if("passthrough".equals(command))VideoCabinService.administrator();
        if(command!=null&&Set.of("live","liveControl","playback","playbackControl","upload","uploadControl").contains(command))throw new BadRequestException("Use the managed video viewing and recording controls");
        return issue(identities.require(device,PlatformCapability.DEVICE_MANAGE),command,args,request,CurrentUser.userId());
    }
    Result managed(RecorderIdentityService.Identity identity,String command,JsonNode args,UUID request){
        identities.validate(identity);return issue(identity,command,args,request,null);
    }
    Result recording(RecorderIdentityService.Identity identity,JsonNode args,UUID request,UUID actor){identities.validate(identity);return issue(identity,"upload",args,request,actor);}
    Result recordingControl(RecorderIdentityService.Identity identity,JsonNode args,UUID request,UUID actor){identities.validate(identity);return issue(identity,"uploadControl",args,request,actor);}
    private Result issue(RecorderIdentityService.Identity identity,String command,JsonNode args,UUID request,UUID actor){
        if(request==null)throw new BadRequestException("A command request ID is required");
        if(command==null||args==null||!args.isObject()||args.toString().length()>20000)throw new BadRequestException("Provide bounded recorder command arguments");
        String hash=fingerprint(command,canonical(args).toString().getBytes(StandardCharsets.UTF_8));
        var replay=jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE id=?",request);if(!replay.isEmpty()){var row=replay.get(0);identities.validate(identity);if(!identity.device().equals(row.get("device_id"))||!identity.organisation().equals(row.get("organisation_id"))||identity.version()!=((Number)row.get("credential_version")).longValue()||!Objects.equals(actor,row.get("actor_id"))||!hash.equals(row.get("request_hash")))throw new BadRequestException("Command request ID was already used for another action");return result(row);}
        if(commandClock!=null&&Set.of("recordings","upload","playback","playbackControl").contains(command))try{args=commandClock.prepare(identity.device(),args);}catch(java.time.DateTimeException invalid){throw new BadRequestException("Choose valid recording times");}
        if(command!=null&&Set.of("recordings","upload","playback").contains(command)&&identity.boundary()!=null){
            try{Instant start=VideoCommandClock.platformTime(args,"startTime",java.time.ZoneId.of(deviceTimezone));if(start==null||start.isBefore(identity.boundary()))throw new BadRequestException("Recordings must start after this vehicle's account assignment");}
            catch(java.time.DateTimeException invalid){throw new BadRequestException("Choose a valid recording start time");}
        }
        UUID device=identity.device();final RecorderProtocol.Command encoded;
        if("attachments".equals(command)){
            if(args==null||!args.isObject())throw new BadRequestException("Provide an alarm identifier");
            var managed=args.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)managed).put("host",properties.publicHost()).put("tcpPort",properties.attachmentPort()).put("udpPort",0).put("alertNumber",request.toString().replace("-",""));args=managed;
        }
        try{encoded=RecorderProtocol.encode(command,args);}catch(IllegalArgumentException invalid){throw new BadRequestException(invalid.getMessage());}
        if(args.has("channel")){int selected=args.path("channel").asInt();var channels=jdbc.queryForObject("SELECT max_video_channels FROM video_recorders WHERE device_id=?",Integer.class,device);if(channels!=null&&selected>channels)throw new BadRequestException("This channel exceeds the recorder's reported capability");}
        Result claimed=tx.execute(status->{
            jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",device);identities.validate(identity);
            jdbc.queryForList("SELECT device_id FROM video_recorders WHERE device_id=? FOR UPDATE",device);
            var previous=jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE id=?",request);
            if(!previous.isEmpty()){
                var row=previous.get(0);if(!device.equals(row.get("device_id"))||!identity.organisation().equals(row.get("organisation_id"))||identity.version()!=((Number)row.get("credential_version")).longValue()||!Objects.equals(actor,row.get("actor_id"))||!hash.equals(row.get("request_hash")))throw new BadRequestException("Command request ID was already used for another action");return result(row);
            }
            if(!connections.online(device))throw new BadRequestException("Recorder is disconnected");
            int sequence=jdbc.queryForObject("SELECT next_sequence FROM video_recorders WHERE device_id=?",Integer.class,device);sequence=sequence>=32767?1:sequence+1;
            jdbc.update("UPDATE video_recorders SET next_sequence=? WHERE device_id=?",sequence,device);
            jdbc.update("INSERT INTO video_recorder_commands(id,device_id,organisation_id,actor_id,credential_version,sequence,message_id,command,request_hash,arguments,status) VALUES(?,?,?,?,?,?,?,?,?,?,'SENT')",request,device,identity.organisation(),actor,identity.version(),sequence,encoded.messageId(),command,hash,json.valueToTree(encoded.safeArguments()).toString());
            jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_RECORDER_COMMAND',?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),actor,device,json.createObjectNode().put("commandId",request.toString()).put("command",command).toString());
            return null;
        });
        if(claimed!=null)return claimed;
        var row=jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=?",request);int sequence=((Number)row.get("sequence")).intValue();
        try{identities.validate(identity);remember(identity,encoded,sequence);connections.send(device,encoded.messageId(),sequence,encoded.body()).whenComplete((ignored,error)->{if(error!=null)failed(request);});}
        catch(RuntimeException unavailable){failed(request);}
        return result(jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=?",request));
    }
    public Result requestAttachments(UUID device,String identifier){
        var identity=identities.transport(device);
        for(var row:jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE device_id=? AND organisation_id=? AND credential_version=? AND message_id=37384 AND status<>'REJECTED' AND created_at>? ORDER BY created_at DESC LIMIT 50",device,identity.organisation(),identity.version(),java.sql.Timestamp.from(Instant.now().minusSeconds(1800)))){
            try{if(identifier.equalsIgnoreCase(json.readTree((String)row.get("arguments")).path("identifierHex").asText()))return result(row);}catch(java.io.IOException ignored){}
        }
        return issue(identity,"attachments",json.createObjectNode().put("identifierHex",identifier),UUID.randomUUID(),null);
    }
    Result deliverEvidence(RecorderIdentityService.Identity identity,UUID request,String identifier){
        var intents=jdbc.queryForList("SELECT deadline_at FROM video_evidence_requests WHERE command_id=? AND device_id=? AND organisation_id=? AND credential_version=?",request,identity.device(),identity.organisation(),identity.version());
        if(intents.size()!=1)throw new IllegalArgumentException("Evidence request is not admitted");
        Instant until=com.trackpro.service.SqlInstant.read(intents.get(0).get("deadline_at")).plusSeconds(1800);if(!until.isAfter(Instant.now()))throw new IllegalArgumentException("Evidence request expired");
        var arguments=json.createObjectNode().put("identifierHex",identifier).put("host",properties.publicHost()).put("tcpPort",properties.attachmentPort()).put("udpPort",0).put("alertNumber",request.toString().replace("-",""));
        if(jdbc.queryForList("SELECT id FROM video_recorder_commands WHERE id=?",request).isEmpty()){
            Result result=managed(identity,"attachments",arguments,request);jdbc.update("UPDATE video_recorder_commands SET admission_until=? WHERE id=?",java.sql.Timestamp.from(until),request);return result;
        }
        var encoded=RecorderProtocol.encode("attachments",arguments);
        int sequence=tx.execute(status->{
            jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",identity.device());identities.validate(identity);jdbc.queryForList("SELECT device_id FROM video_recorders WHERE device_id=? FOR UPDATE",identity.device());
            var row=jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=? FOR UPDATE",request);
            if(!identity.device().equals(row.get("device_id"))||!identity.organisation().equals(row.get("organisation_id"))||identity.version()!=((Number)row.get("credential_version")).longValue()||row.get("actor_id")!=null||((Number)row.get("message_id")).intValue()!=0x9208)throw new IllegalArgumentException("Evidence command changed");
            if(!connections.online(identity.device()))throw new BadRequestException("Recorder is disconnected");
            int next=jdbc.queryForObject("SELECT next_sequence FROM video_recorders WHERE device_id=?",Integer.class,identity.device());next=next>=32767?1:next+1;jdbc.update("UPDATE video_recorders SET next_sequence=? WHERE device_id=?",next,identity.device());
            jdbc.update("UPDATE video_recorder_commands SET sequence=?,status='SENT',response=NULL,admission_until=?,request_hash=?,arguments=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",next,java.sql.Timestamp.from(until),fingerprint("attachments",encoded.body()),json.valueToTree(encoded.safeArguments()).toString(),request);
            jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_EVIDENCE_RETRY',NULL,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),identity.device(),json.createObjectNode().put("commandId",request.toString()).toString());return next;
        });
        try{identities.validate(identity);remember(identity,encoded,sequence);connections.send(identity.device(),encoded.messageId(),sequence,encoded.body()).whenComplete((ignored,error)->{if(error!=null)failed(request);});}catch(RuntimeException unavailable){failed(request);}
        return result(jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=?",request));
    }
    private void failed(UUID request){jdbc.update("UPDATE video_recorder_commands SET status='UNCONFIRMED',response='Recorder delivery is unconfirmed',updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='SENT'",request);}
    public boolean connected(UUID device){return connections.online(device);}
    private void remember(RecorderIdentityService.Identity identity,RecorderProtocol.Command command,int sequence){
        var session=connections.current(identity.device());if(session==null)return;int count=Math.max(1,(command.body().length+1022)/1023);var packets=new ArrayList<byte[]>();
        for(int part=1;part<=count;part++)packets.add(MettaCodec.encode(new MettaCodec.Message(command.messageId(),session.terminal(),sequence,session.version(),count,part,Arrays.copyOfRange(command.body(),(part-1)*1023,Math.min(part*1023,command.body().length)))));
        synchronized(downlinks){downlinks.entrySet().removeIf(entry->entry.getValue().expires().isBefore(Instant.now()));while(downlinks.size()>=256)downlinks.remove(downlinks.keySet().iterator().next());downlinks.put(identity.device()+":"+sequence,new Downlink(identity.version(),session.version(),Instant.now().plusSeconds(600),List.copyOf(packets)));}
    }
    public boolean resend(RecorderIdentityService.Identity identity,byte[] body,MettaConnections.Session session){
        var reader=new MettaCodec.Reader(body);int sequence=reader.u16(),count=reader.u8();if(count<1||reader.remaining()!=count*2)throw new IllegalArgumentException("Invalid downlink resend request");
        var cached=downlinks.get(identity.device()+":"+sequence);if(cached==null||cached.version()!=identity.version()||cached.protocolVersion()!=session.version()||cached.expires().isBefore(Instant.now()))return false;
        var requested=new LinkedHashSet<Integer>();for(int i=0;i<count;i++){int number=reader.u16();if(number<1||number>cached.packets().size())throw new IllegalArgumentException("Invalid downlink packet number");requested.add(number);}
        identities.validate(identity);for(int number:requested)session.channel().writeAndFlush(io.netty.buffer.Unpooled.wrappedBuffer(cached.packets().get(number-1)));return true;
    }
    public List<Result> history(UUID device,int limit,int offset){var identity=identities.require(device,PlatformCapability.DEVICE_READ);if(limit<1||limit>100||offset<0||offset>1000000)throw new BadRequestException("Invalid recorder history page");var params=new ArrayList<Object>(List.of(device,identity.organisation()));String boundary="";if(identity.boundary()!=null){boundary=" AND created_at>=?";params.add(java.sql.Timestamp.from(identity.boundary()));}params.add(limit);params.add(offset);return jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE device_id=? AND organisation_id=?"+boundary+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?",params.toArray()).stream().map(RecorderCommandService::result).toList();}
    public void acknowledge(RecorderIdentityService.Identity identity,byte[] body){
        if(body.length!=5)throw new IllegalArgumentException("Invalid command acknowledgement");var r=new MettaCodec.Reader(body);int sequence=r.u16(),message=r.u16(),code=r.u8();if(code>3)throw new IllegalArgumentException("Invalid command result");
        String status=code!=0?"REJECTED":Set.of(0x9003,0x8104,0x9205,0x9206).contains(message)?"ACCEPTED":"COMPLETED";
        jdbc.update("UPDATE video_recorder_commands SET status=?,response=?,updated_at=CURRENT_TIMESTAMP WHERE device_id=? AND credential_version=? AND sequence=? AND message_id=? AND status IN ('SENT','ACCEPTED')",status,json.createObjectNode().put("result",code).toString(),identity.device(),identity.version(),sequence,message);
    }
    public void capabilities(RecorderIdentityService.Identity identity,byte[] bytes){var capabilities=RecorderProtocol.capabilities(bytes);jdbc.update("UPDATE video_recorders SET max_video_channels=?,capabilities=?,capabilities_at=CURRENT_TIMESTAMP WHERE device_id=? AND credential_version=?",capabilities.get("supportedVideoChannels"),json.valueToTree(capabilities).toString(),identity.device(),identity.version());jdbc.update("UPDATE video_recorder_commands SET status='COMPLETED',response=?,updated_at=CURRENT_TIMESTAMP WHERE device_id=? AND credential_version=? AND message_id=36867 AND status IN ('SENT','ACCEPTED')",json.valueToTree(capabilities).toString(),identity.device(),identity.version());}
    public void parameterReply(RecorderIdentityService.Identity identity,byte[] bytes){var reply=RecorderProtocol.parameterReply(bytes);int changed=jdbc.update("UPDATE video_recorder_commands SET status='COMPLETED',response=?,updated_at=CURRENT_TIMESTAMP WHERE device_id=? AND credential_version=? AND sequence=? AND message_id=33028 AND status IN ('SENT','ACCEPTED')",json.valueToTree(reply).toString(),identity.device(),identity.version(),reply.get("responseSequence"));if(changed>0&&settings!=null&&settings.getIfAvailable()!=null)settings.getObject().received(identity,reply);}
    public void recordingReply(RecorderIdentityService.Identity identity,int message,byte[] bytes){
        if(message==0x1205&&resources!=null){resources.accept(identity,bytes);return;}
        var reader=new MettaCodec.Reader(bytes);int sequence=reader.u16();var response=json.createObjectNode();String status;int command;
        if(message==0x1206){if(reader.remaining()!=1)throw new IllegalArgumentException("Invalid recording completion");int result=reader.u8();if(result>1)throw new IllegalArgumentException("Invalid recording completion result");response.put("deviceResult",result).put("mediaVerification","tracked separately");status=result==0?"COMPLETED":"REJECTED";command=0x9206;}
        else{long total=reader.u32();int count=reader.remaining()/28;if(total>10000||reader.remaining()%28!=0||count>total)throw new IllegalArgumentException("Invalid recording resource list");response.put("reportedResources",total).put("receivedResources",count);status=count==total?"COMPLETED":"ACCEPTED";command=0x9205;}
        jdbc.update("UPDATE video_recorder_commands SET status=?,response=?,updated_at=CURRENT_TIMESTAMP WHERE device_id=? AND credential_version=? AND sequence=? AND message_id=? AND status IN ('SENT','ACCEPTED')",status,response.toString(),identity.device(),identity.version(),sequence,command);
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=30000) public void expire(){jdbc.update("UPDATE video_recorder_commands SET status='TIMED_OUT',updated_at=CURRENT_TIMESTAMP WHERE status IN ('SENT','ACCEPTED') AND created_at<?",java.sql.Timestamp.from(Instant.now().minusSeconds(300)));}
}
