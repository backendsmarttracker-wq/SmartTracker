package com.trackpro.video;

import com.fasterxml.jackson.databind.*;
import com.trackpro.exception.*;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.*;
import com.trackpro.service.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Review is append-only: marking an alarm false never removes it or its original evidence. */
@Service
public class VideoEvidenceWorkflows {
    record Scene(UUID device,UUID organisation,Instant boundary,UUID gps,Map<String,Object> event){}
    private final JdbcTemplate jdbc;private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;private final ObjectMapper json;private final TransactionTemplate tx;
    public VideoEvidenceWorkflows(JdbcTemplate jdbc,DeviceDirectoryService directory,DeviceLicenceGate licences,ObjectMapper json,PlatformTransactionManager manager){this.jdbc=jdbc;this.directory=directory;this.licences=licences;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    Scene context(UUID device,UUID event,boolean write){
        directory.require(device,write?PlatformCapability.DEVICE_MANAGE:PlatformCapability.DEVICE_READ);var rows=jdbc.queryForList("SELECT organisation_id,data_visible_from,gateway_device_id FROM devices WHERE id=? AND lower(device_type)='dashcam' AND archived_at IS NULL",device);if(rows.size()!=1||rows.get(0).get("organisation_id")==null)throw new NotFoundException("Camera not found");licences.require(device,"video");var row=rows.get(0);UUID organisation=(UUID)row.get("organisation_id");Instant boundary=row.get("data_visible_from")==null?null:SqlInstant.read(row.get("data_visible_from"));Map<String,Object> selected=Map.of();
        if(event!=null){var events=jdbc.queryForList("SELECT e.*,v.organisation_id AS snapshot_org FROM dashcam_events e LEFT JOIN video_event_details v ON v.event_id=e.id WHERE e.id=? AND e.device_id=?",event,device);if(events.size()!=1||events.get(0).get("snapshot_org")!=null&&!organisation.equals(events.get(0).get("snapshot_org"))||boundary!=null&&SqlInstant.read(events.get(0).get("event_time")).isBefore(boundary))throw new NotFoundException("Camera event not found");selected=events.get(0);}
        return new Scene(device,organisation,boundary,row.get("gateway_device_id") instanceof UUID gps?gps:device,selected);
    }
    static String fingerprint(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    static Timestamp time(Instant value){return value==null?null:Timestamp.from(value);}
    void audit(String type,UUID subject,JsonNode details){audit(CurrentUser.userId(),type,subject,details);}
    void audit(UUID actor,String type,UUID subject,JsonNode details){jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,?,?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),type,actor,subject,details.toString());}
    public record AnnotationRequest(UUID requestId,String body,List<String> tags,Boolean falsePositive,String reason){}
    public record Annotation(UUID id,String body,List<String> tags,Boolean falsePositive,String reason,UUID actorId,Instant createdAt){}
    public record Notes(List<Annotation> content,long total,Boolean falsePositive,String reviewReason){}
    private Annotation annotation(Map<String,Object> row){List<String> tags;try{tags=json.readerForListOf(String.class).readValue((String)row.get("tags"));}catch(Exception invalid){tags=List.of();}return new Annotation((UUID)row.get("id"),(String)row.get("body"),tags,(Boolean)row.get("false_positive"),(String)row.get("review_reason"),(UUID)row.get("actor_id"),SqlInstant.read(row.get("created_at")));}
    public Notes notes(UUID device,UUID event,int limit,int offset){var scene=context(device,event,false);if(limit<1||limit>100||offset<0||offset>10000)throw new BadRequestException("Choose a bounded annotation page");var rows=jdbc.queryForList("SELECT * FROM video_event_annotations WHERE event_id=? AND organisation_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",event,scene.organisation(),limit,offset);long count=jdbc.queryForObject("SELECT count(*) FROM video_event_annotations WHERE event_id=? AND organisation_id=?",Long.class,event,scene.organisation());var review=jdbc.queryForList("SELECT false_positive,reason FROM video_event_reviews WHERE event_id=? AND organisation_id=?",event,scene.organisation());return new Notes(rows.stream().map(this::annotation).toList(),count,review.isEmpty()?null:(Boolean)review.get(0).get("false_positive"),review.isEmpty()?null:(String)review.get(0).get("reason"));}
    public Annotation annotate(UUID device,UUID event,AnnotationRequest request){
        if(request==null||request.requestId()==null||request.body()==null||request.body().length()>2000||request.tags()==null||request.tags().size()>10||request.reason()!=null&&request.reason().length()>500||request.falsePositive()!=null&&(request.reason()==null||request.reason().isBlank()))throw new BadRequestException("Provide a note of at most 2000 characters, at most 10 short tags and a reason for false-alarm review");
        var tags=new TreeSet<String>();for(String tag:request.tags()){if(tag==null||!tag.matches("[A-Za-z0-9][A-Za-z0-9 _-]{0,39}"))throw new BadRequestException("Tags use 1-40 letters, numbers, spaces or hyphens");tags.add(tag.trim().toLowerCase(Locale.ROOT));}if(request.body().isBlank()&&tags.isEmpty()&&request.falsePositive()==null)throw new BadRequestException("Write a note, add tags or record a false-alarm review");
        String body=request.body().trim(),reason=request.reason()==null?null:request.reason().trim(),encodedTags=json.valueToTree(tags).toString();String hash=fingerprint(body+"\n"+encodedTags+"\n"+request.falsePositive()+"\n"+reason);
        return tx.execute(status->{jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",device);var scene=context(device,event,true);var existing=jdbc.queryForList("SELECT * FROM video_event_annotations WHERE id=?",request.requestId());if(!existing.isEmpty()){var row=existing.get(0);if(!event.equals(row.get("event_id"))||!scene.organisation().equals(row.get("organisation_id"))||!CurrentUser.userId().equals(row.get("actor_id"))||!hash.equals(row.get("request_hash")))throw new BadRequestException("Annotation request ID belongs to another action");return annotation(row);}
            jdbc.update("INSERT INTO video_event_annotations(id,event_id,device_id,organisation_id,actor_id,request_hash,body,tags,false_positive,review_reason) VALUES(?,?,?,?,?,?,?,?,?,?)",request.requestId(),event,device,scene.organisation(),CurrentUser.userId(),hash,body,encodedTags,request.falsePositive(),reason);
            if(request.falsePositive()!=null){if(jdbc.update("UPDATE video_event_reviews SET false_positive=?,reason=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP WHERE event_id=? AND organisation_id=?",request.falsePositive(),reason,CurrentUser.userId(),event,scene.organisation())==0)jdbc.update("INSERT INTO video_event_reviews(event_id,device_id,organisation_id,false_positive,reason,reviewed_by) VALUES(?,?,?,?,?,?)",event,device,scene.organisation(),request.falsePositive(),reason,CurrentUser.userId());}
            audit("VIDEO_EVENT_ANNOTATED",event,json.createObjectNode().put("annotationId",request.requestId().toString()).put("falsePositive",request.falsePositive()).set("tags",json.valueToTree(tags)));return annotation(jdbc.queryForMap("SELECT * FROM video_event_annotations WHERE id=?",request.requestId()));
        });
    }
    static String safeText(Object input){String value=Objects.toString(input,"");value=value.replaceAll("(?is)-----BEGIN[^-]+-----.*?-----END[^-]+-----","[sensitive material omitted]").replaceAll("(?i)https?://\\S+","[link omitted]").replaceAll("(?i)(password|secret|token|api[_ -]?key|credential)\\s*[:=]\\s*[^\\s,;]+","$1=[redacted]").replaceAll("[A-Za-z0-9_+/=-]{32,}","[long identifier omitted]");return value.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]","");}
}
