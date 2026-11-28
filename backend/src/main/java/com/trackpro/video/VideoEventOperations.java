package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.*;
import com.trackpro.security.*;
import com.trackpro.service.*;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.geocode.ReverseGeocodeService;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class VideoEventOperations {
    @org.springframework.beans.factory.annotation.Autowired private RecorderProperties properties;
    private final JdbcTemplate jdbc;private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;private final ObjectMapper json;private final TransactionTemplate tx;private final ReverseGeocodeService geocode;
    public VideoEventOperations(JdbcTemplate jdbc,DeviceDirectoryService directory,DeviceLicenceGate licences,ObjectMapper json,PlatformTransactionManager manager,ReverseGeocodeService geocode){this.jdbc=jdbc;this.directory=directory;this.licences=licences;this.json=json;this.geocode=geocode;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    public void record(UUID event,UUID device,UUID organisation,RecorderClock.Reading clock){
        if(organisation==null)return;
        jdbc.update("INSERT INTO video_event_details(event_id,device_id,organisation_id,raw_time,clock_state) VALUES(?,?,?,?,?)",event,device,organisation,clock.raw()==null?null:Timestamp.from(clock.raw()),clock.state());
    }
    private com.trackpro.model.DeviceEntity require(UUID id,boolean write){var device=directory.require(id,write?PlatformCapability.DEVICE_MANAGE:PlatformCapability.DEVICE_READ);if(!"dashcam".equalsIgnoreCase(device.getDeviceType())||device.getOrganisation()==null)throw new NotFoundException("Camera not found");licences.require(id,"video");return device;}
    public record Page(List<Map<String,Object>> content,long total,int limit,int offset){}
    public Page events(UUID device,String state,String search,Instant from,Instant to,int limit,int offset,boolean priority){
        var camera=require(device,false);if(limit<1||limit>200||offset<0||offset>100000||search!=null&&search.length()>100||state!=null&&!Set.of("NEW","ACKNOWLEDGED","RESOLVED").contains(state))throw new BadRequestException("Choose a valid event filter and page");
        var parameters=new ArrayList<Object>();parameters.add(device);parameters.add(camera.getOrganisation().getId());String where="e.device_id=? AND (v.organisation_id IS NULL OR v.organisation_id=?)";
        if(camera.getDataVisibleFrom()!=null){where+=" AND e.event_time>=?";parameters.add(Timestamp.from(camera.getDataVisibleFrom()));}
        if(state!=null){where+=" AND coalesce(v.handling_state,'NEW')=?";parameters.add(state);}
        if(priority)where+=" AND e.severity IN ('HIGH','CRITICAL')";
        if(from!=null){where+=" AND e.event_time>=?";parameters.add(Timestamp.from(from));}if(to!=null){where+=" AND e.event_time<=?";parameters.add(Timestamp.from(to));}
        if(search!=null&&!search.isBlank()){where+=" AND lower(e.event_type) LIKE ? ESCAPE '!'";parameters.add("%"+search.toLowerCase(Locale.ROOT).replace(' ','_').replace("!","!!").replace("%","!%").replace("_","!_")+"%");}
        String joined=" FROM dashcam_events e LEFT JOIN video_event_details v ON v.event_id=e.id WHERE "+where;
        long count=jdbc.queryForObject("SELECT count(*)"+joined,Long.class,parameters.toArray());parameters.add(limit);parameters.add(offset);
        var rows=jdbc.queryForList("SELECT e.id,e.device_id,e.event_time,e.received_at,e.event_type,e.severity,e.latitude,e.longitude,e.speed_kph,e.metadata,coalesce(v.handling_state,'NEW') AS handling_state,v.handled_by,v.handled_at,v.handling_note,v.address,v.clock_state,v.corroboration,v.corroboration_reason,coalesce((SELECT CASE WHEN count(*)=sum(CASE WHEN p.state='READY' THEN 1 ELSE 0 END) THEN 'READY' WHEN sum(CASE WHEN p.state IN ('PENDING','RECEIVING') THEN 1 ELSE 0 END)>0 THEN 'RECEIVING' WHEN sum(CASE WHEN p.state='REVIEW' THEN 1 ELSE 0 END)>0 THEN 'REVIEW' WHEN sum(CASE WHEN p.state='NO_MEDIA' THEN 1 ELSE 0 END)>0 THEN 'NO_MEDIA' ELSE 'CANCELLED' END FROM video_panic_evidence p WHERE p.event_id=e.id HAVING count(*)>0),(SELECT r.state FROM video_evidence_requests r WHERE r.event_id=e.id)) AS evidence_state,(SELECT count(*) FROM video_media m WHERE m.event_id=e.id AND m.upload_state='STORED' AND m.deleted_at IS NULL AND (m.legal_hold=true OR m.expires_at>CURRENT_TIMESTAMP)) AS stored_files"+joined+" ORDER BY e.event_time DESC,e.id LIMIT ? OFFSET ?",parameters.toArray());return new Page(rows,count,limit,offset);
    }
    public int handle(UUID device,List<UUID> ids,String state,String note){
        if(ids==null||ids.isEmpty()||ids.size()>200||ids.stream().anyMatch(Objects::isNull)||state==null||!Set.of("ACKNOWLEDGED","RESOLVED").contains(state)||note!=null&&note.length()>500)throw new BadRequestException("Choose 1–200 events, acknowledged or resolved, and a note of at most 500 characters");
        var unique=ids.stream().distinct().sorted().toList();return tx.execute(status->{
            jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",device);var camera=require(device,true);int changed=0;
            for(UUID id:unique){var events=jdbc.queryForList("SELECT event_time FROM dashcam_events WHERE id=? AND device_id=? FOR UPDATE",id,device);if(events.size()!=1||camera.getDataVisibleFrom()!=null&&SqlInstant.read(events.get(0).get("event_time")).isBefore(camera.getDataVisibleFrom()))throw new NotFoundException("Some events are outside the camera's account scope");
                var details=jdbc.queryForList("SELECT organisation_id,handling_state FROM video_event_details WHERE event_id=? FOR UPDATE",id);String before=details.isEmpty()?"NEW":(String)details.get(0).get("handling_state");if(!details.isEmpty()&&!camera.getOrganisation().getId().equals(details.get(0).get("organisation_id")))throw new NotFoundException("Some events are outside the camera's account scope");
                if(before.equals("RESOLVED")&&!state.equals(before))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Resolved events cannot be acknowledged again");
                if(before.equals(state))continue;if(details.isEmpty())jdbc.update("INSERT INTO video_event_details(event_id,device_id,organisation_id) VALUES(?,?,?)",id,device,camera.getOrganisation().getId());
                jdbc.update("UPDATE video_event_details SET handling_state=?,handled_by=?,handled_at=CURRENT_TIMESTAMP,handling_note=? WHERE event_id=?",state,CurrentUser.userId(),note==null?null:note.trim(),id);audit("VIDEO_ALARM_HANDLED",id,json.createObjectNode().put("from",before).put("to",state).put("note",note).put("batchSize",unique.size()).toString());changed++;
            }return changed;
        });
    }
    private void audit(String type,UUID subject,String details){jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,?,?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),type,CurrentUser.userId(),subject,details);}
    public record Preferences(boolean notice,boolean sound){}
    public Preferences preferences(){var rows=jdbc.queryForList("SELECT notice,sound FROM video_notice_preferences WHERE user_id=?",CurrentUser.userId());return rows.isEmpty()?new Preferences(true,false):new Preferences(Boolean.TRUE.equals(rows.get(0).get("notice")),Boolean.TRUE.equals(rows.get(0).get("sound")));}
    public Preferences preferences(Preferences next){return tx.execute(status->{jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE",CurrentUser.userId());var before=preferences();if(jdbc.update("UPDATE video_notice_preferences SET notice=?,sound=?,updated_at=CURRENT_TIMESTAMP WHERE user_id=?",next.notice(),next.sound(),CurrentUser.userId())==0)jdbc.update("INSERT INTO video_notice_preferences(user_id,notice,sound) VALUES(?,?,?)",CurrentUser.userId(),next.notice(),next.sound());audit("VIDEO_NOTICE_PREFERENCES",CurrentUser.userId(),json.createObjectNode().set("before",json.valueToTree(before)).toString());return next;});}
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=45000,fixedDelay=30000)
    public void addresses(){if(properties==null||!properties.enabled())return;for(var row:jdbc.queryForList("SELECT v.event_id,e.latitude,e.longitude FROM video_event_details v JOIN dashcam_events e ON e.id=v.event_id JOIN devices d ON d.id=v.device_id WHERE v.address IS NULL AND v.address_attempts<4 AND v.next_address_at<=CURRENT_TIMESTAMP AND d.organisation_id=v.organisation_id AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from) AND e.latitude IS NOT NULL AND e.longitude IS NOT NULL ORDER BY v.next_address_at LIMIT 10")){
        UUID event=(UUID)row.get("event_id");String address=null;try{double lat=((Number)row.get("latitude")).doubleValue(),lon=((Number)row.get("longitude")).doubleValue();if(lat!=0||lon!=0)address=geocode.reverse(lat,lon).map(ReverseGeocodeService.Result::label).orElse(null);}catch(RuntimeException unavailable){}
        jdbc.update("UPDATE video_event_details SET address=?,address_attempts=address_attempts+1,next_address_at=? WHERE event_id=? AND address IS NULL",address,Timestamp.from(Instant.now().plusSeconds(300)),event);
    }}
}
