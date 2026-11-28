package com.trackpro.video;

import com.fasterxml.jackson.databind.*;
import com.trackpro.service.SqlInstant;
import com.trackpro.telemetry.HardwareSignals;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Independent GPS evidence marks uncertainty without deleting, hiding or rewriting a recorder alarm. */
@Service
public class VideoEventCorroboration {
    private final JdbcTemplate jdbc;private final ObjectMapper json;
    @Value("${VIDEO_EVENT_CORROBORATION_ENABLED:false}") private boolean enabled;
    public VideoEventCorroboration(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}
    public record Point(Instant at,double speed){}
    public record Result(String state,String reason,double changePerSecond,int samples){}
    private static final Set<String> BRAKING=Set.of("HARSH_BRAKE","FORWARD_COLLISION","PEDESTRIAN_COLLISION");
    public static Result evaluate(String type,Instant captured,String clock,List<Point> samples){boolean braking=BRAKING.contains(type),acceleration="HARSH_ACCEL".equals(type);if(!braking&&!acceleration)return new Result("NOT_APPLICABLE","GPS speed change cannot verify this alarm type",0,0);if(captured==null||"UNKNOWN".equals(clock))return new Result("INSUFFICIENT_DATA","Recorder capture time is unverified",0,0);
        var near=samples.stream().filter(point->Double.isFinite(point.speed())&&point.speed()>=0&&point.speed()<=300&&Math.abs(Duration.between(captured,point.at()).toMillis())<=20000).sorted(Comparator.comparing(Point::at)).toList();double best=0;int pairs=0;
        for(int n=1;n<near.size();n++){double seconds=Duration.between(near.get(n-1).at(),near.get(n).at()).toMillis()/1000.0;if(seconds<=0||seconds>20)continue;double delta=(near.get(n).speed()-near.get(n-1).speed())/seconds;double directed=braking?-delta:delta;best=Math.max(best,directed);pairs++;}
        if(pairs==0)return new Result("INSUFFICIENT_DATA","No valid recent GPS pair brackets the alarm window",0,near.size());return new Result(best>=6?"CONFIRMED":"UNCONFIRMED",best>=6?"GPS speed change supports the recorder alarm":"GPS did not corroborate the alarm; review the original evidence",Math.round(best*10)/10.0,near.size());
    }
    private boolean validFix(Map<String,Object> point){if(!(point.get("latitude") instanceof Number lat)||!(point.get("longitude") instanceof Number lon)||!Double.isFinite(lat.doubleValue())||!Double.isFinite(lon.doubleValue())||Math.abs(lat.doubleValue())>90||Math.abs(lon.doubleValue())>180||lat.doubleValue()==0&&lon.doubleValue()==0)return false;boolean satellite=point.get("satellites") instanceof Number satellites&&satellites.intValue()>=4;String raw=Objects.toString(point.get("raw_payload"),"");try{JsonNode payload=json.readTree(raw);if(payload==null)return satellite;Boolean fix=HardwareSignals.gpsFix(payload);if(Boolean.FALSE.equals(fix))return false;if(Set.of("jt808","mettax").contains(payload.path("source").asText()))return payload.path("deviceTimeKnown").asBoolean(false)&&(payload.path("statusFlags").asLong()&2)!=0;return Boolean.TRUE.equals(fix)||satellite;}catch(Exception invalid){return satellite;}}
    public int sweep(){int changed=0;for(var event:jdbc.queryForList("SELECT v.event_id,v.device_id,v.organisation_id,v.clock_state,v.corroboration_attempts,e.event_type,e.event_time,d.gateway_device_id FROM video_event_details v JOIN dashcam_events e ON e.id=v.event_id JOIN devices d ON d.id=v.device_id WHERE v.corroboration IN ('NOT_CHECKED','INSUFFICIENT_DATA') AND v.corroboration_attempts<6 AND v.next_corroboration_at<=CURRENT_TIMESTAMP AND e.received_at<? AND d.organisation_id=v.organisation_id AND d.archived_at IS NULL AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from) ORDER BY v.next_corroboration_at,v.event_id LIMIT 50",Timestamp.from(Instant.now().minusSeconds(25)))){
        UUID device=(UUID)event.get("device_id"),gps=event.get("gateway_device_id") instanceof UUID linked?linked:device;Instant captured=SqlInstant.read(event.get("event_time"));var points=new ArrayList<Point>();var trackers=jdbc.queryForList("SELECT organisation_id,data_visible_from,archived_at FROM devices WHERE id=?",gps);boolean visible=trackers.size()==1&&event.get("organisation_id").equals(trackers.get(0).get("organisation_id"))&&trackers.get(0).get("archived_at")==null&&(trackers.get(0).get("data_visible_from")==null||!captured.minusSeconds(20).isBefore(SqlInstant.read(trackers.get(0).get("data_visible_from"))));
        if(visible)for(var point:jdbc.queryForList("SELECT event_time,speed_kph,latitude,longitude,satellites,raw_payload FROM telemetry_events WHERE device_id=? AND event_time>=? AND event_time<=? AND speed_kph IS NOT NULL ORDER BY event_time,id LIMIT 200",gps,Timestamp.from(captured.minusSeconds(20)),Timestamp.from(captured.plusSeconds(20))))if(validFix(point))points.add(new Point(SqlInstant.read(point.get("event_time")),((Number)point.get("speed_kph")).doubleValue()));
        var result=evaluate(VideoEventTypes.of((String)event.get("event_type")).type(),captured,(String)event.get("clock_state"),points);changed+=jdbc.update("UPDATE video_event_details SET corroboration=?,corroboration_reason=?,corroboration_attempts=corroboration_attempts+1,next_corroboration_at=? WHERE event_id=? AND organisation_id=? AND EXISTS(SELECT 1 FROM devices d JOIN dashcam_events e ON e.device_id=d.id WHERE e.id=? AND d.organisation_id=? AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from))",result.state(),result.reason(),Timestamp.from(Instant.now().plusSeconds(30)),event.get("event_id"),event.get("organisation_id"),event.get("event_id"),event.get("organisation_id"));
    }return changed;}
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=90000,fixedDelay=30000) public void drain(){if(enabled)sweep();}
}
