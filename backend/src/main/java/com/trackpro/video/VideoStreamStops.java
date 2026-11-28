package com.trackpro.video;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.service.SqlInstant;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable stop intent is written with revoked viewing admission, before any best-effort downlink. */
@Service
public class VideoStreamStops {
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final RecorderCommandService commands;private final ObjectMapper json;private final VideoLiveProperties properties;private final TransactionTemplate tx;
    public VideoStreamStops(JdbcTemplate jdbc,RecorderIdentityService identities,RecorderCommandService commands,ObjectMapper json,VideoLiveProperties properties,PlatformTransactionManager manager){this.jdbc=jdbc;this.identities=identities;this.commands=commands;this.json=json;this.properties=properties;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    void prepare(VideoLiveSessions.Stream stream){if(jdbc.queryForObject("SELECT count(*) FROM video_stream_stop_requests WHERE stream_id=?",Integer.class,stream.id())==0)jdbc.update("INSERT INTO video_stream_stop_requests(stream_id,device_id,organisation_id,credential_version,channel,playback) VALUES(?,?,?,?,?,?)",stream.id(),stream.device(),stream.organisation(),stream.version(),stream.channel(),stream.playback()!=null);}
    boolean pending(RecorderIdentityService.Identity identity,int channel){return jdbc.queryForObject("SELECT count(*) FROM video_stream_stop_requests WHERE device_id=? AND organisation_id=? AND credential_version=? AND channel=? AND state IN ('WAITING','FAILED')",Integer.class,identity.device(),identity.organisation(),identity.version(),channel)>0;}
    public void dispatch(UUID id){var row=tx.execute(status->{var rows=jdbc.queryForList("SELECT * FROM video_stream_stop_requests WHERE stream_id=? AND state='WAITING' AND next_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP) FOR UPDATE SKIP LOCKED",id);if(rows.isEmpty())return null;jdbc.update("UPDATE video_stream_stop_requests SET lease_until=? WHERE stream_id=?",Timestamp.from(Instant.now().plusSeconds(15)),id);return rows.get(0);});if(row==null)return;
        try{var identity=identities.transport((UUID)row.get("device_id"));if(identity.version()!=((Number)row.get("credential_version")).longValue()||!identity.organisation().equals(row.get("organisation_id"))){finish(id,"CANCELLED",null);return;}identities.validate(identity);
            if(row.get("command_id") instanceof UUID command){var results=jdbc.queryForList("SELECT status,created_at FROM video_recorder_commands WHERE id=?",command);if(!results.isEmpty()){if("COMPLETED".equals(results.get(0).get("status"))){finish(id,"ACKNOWLEDGED",null);return;}if("SENT".equals(results.get(0).get("status"))&&SqlInstant.read(results.get(0).get("created_at")).isAfter(Instant.now().minusSeconds(8))){later(id,1);return;}}}
            if(((Number)row.get("attempts")).intValue()>=10){finish(id,"FAILED","Recorder stop was not acknowledged; reconnect or re-enrol the recorder");return;}if(!commands.connected(identity.device())){later(id,5);return;}
            UUID command=UUID.randomUUID();jdbc.update("UPDATE video_stream_stop_requests SET command_id=?,attempts=attempts+1 WHERE stream_id=?",command,id);boolean playback=Boolean.TRUE.equals(row.get("playback"));var args=json.createObjectNode().put("channel",((Number)row.get("channel")).intValue()).put("control",playback?2:0);if(playback)args.put("speed",0);else args.put("closeType",0).put("streamType",0);commands.managed(identity,playback?"playbackControl":"liveControl",args,command);later(id,1);
        }catch(org.springframework.security.access.AccessDeniedException|IllegalArgumentException revoked){finish(id,"CANCELLED","Recorder video access or ownership changed");}
        catch(RuntimeException unavailable){jdbc.update("UPDATE video_stream_stop_requests SET attempts=attempts+1,last_error=? WHERE stream_id=?",unavailable.getClass().getSimpleName(),id);later(id,5);}
    }
    private void later(UUID id,int seconds){jdbc.update("UPDATE video_stream_stop_requests SET next_at=?,lease_until=NULL WHERE stream_id=? AND state='WAITING'",Timestamp.from(Instant.now().plusSeconds(seconds)),id);}
    private void finish(UUID id,String state,String reason){jdbc.update("UPDATE video_stream_stop_requests SET state=?,lease_until=NULL,last_error=? WHERE stream_id=?",state,reason,id);}
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=3000,fixedDelay=1000) public void drain(){if(!properties.enabled())return;for(var row:jdbc.queryForList("SELECT stream_id FROM video_stream_stop_requests WHERE state='WAITING' AND next_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP) ORDER BY next_at,stream_id LIMIT 20"))dispatch((UUID)row.get("stream_id"));}
}
