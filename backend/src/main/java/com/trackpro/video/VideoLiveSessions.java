package com.trackpro.video;

import com.trackpro.exception.*;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class VideoLiveSessions {
    public record Playback(UUID resource,Instant start,Instant end,int storage,boolean paused){}
    public record Stream(UUID id,UUID device,UUID organisation,long version,int channel,String quality,String state,int attempts,Instant lastStart,Instant lastFrame,String error,Playback playback) {
        public Stream(UUID id,UUID device,UUID organisation,long version,int channel,String quality,String state,int attempts,Instant lastStart,Instant lastFrame,String error){this(id,device,organisation,version,channel,quality,state,attempts,lastStart,lastFrame,error,null);}
        String path(){return "native-"+id.toString().replace("-","");}
    }
    public record View(UUID id,UUID streamId,UUID deviceId,int channel,String quality,String state,String error,String token,Instant expiresAt){}
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final VideoLiveProperties properties;private final VideoLiveTokens tokens;private final TransactionTemplate tx;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<VideoCabinService> cabin;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<VideoStreamStops> stops;
    public VideoLiveSessions(JdbcTemplate jdbc,RecorderIdentityService identities,VideoLiveProperties properties,VideoLiveTokens tokens,PlatformTransactionManager manager){this.jdbc=jdbc;this.identities=identities;this.properties=properties;this.tokens=tokens;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    static Stream stream(Map<String,Object> row){Playback playback=row.get("playback_resource_id")==null?null:new Playback((UUID)row.get("playback_resource_id"),instant(row.get("playback_start")),instant(row.get("playback_end")),((Number)row.get("playback_storage")).intValue(),Boolean.TRUE.equals(row.get("playback_paused")));return new Stream((UUID)row.get("id"),(UUID)row.get("device_id"),(UUID)row.get("organisation_id"),((Number)row.get("credential_version")).longValue(),((Number)row.get("channel")).intValue(),(String)row.get("quality"),(String)row.get("state"),((Number)row.get("attempts")).intValue(),instant(row.get("last_start_at")),instant(row.get("last_frame_at")),(String)row.get("error"),playback);}
    private static Instant instant(Object value){return value==null?null:com.trackpro.service.SqlInstant.read(value);}
    public View start(UUID device,int channel,String quality){
        return start(device,channel,quality,null);
    }
    public View playback(UUID device,UUID resource,String quality){
        var identity=identities.require(device,PlatformCapability.DEVICE_READ);
        var rows=jdbc.queryForList("SELECT r.* FROM video_recording_resources r JOIN video_recorder_commands c ON c.id=r.command_id WHERE r.id=? AND c.device_id=? AND c.organisation_id=? AND c.credential_version=? AND c.status IN ('ACCEPTED','COMPLETED')",resource,device,identity.organisation(),identity.version());
        if(rows.size()!=1)throw new NotFoundException("Recording resource not found");var row=rows.get(0);Instant from=instant(row.get("start_at")),to=instant(row.get("end_at"));
        if(identity.boundary()!=null&&from.isBefore(identity.boundary()))throw new NotFoundException("Recording predates the vehicle assignment");
        if(!to.isAfter(from)||Duration.between(from,to).compareTo(Duration.ofHours(24))>0||((Number)row.get("media_type")).intValue()==1)throw new BadRequestException("Choose a video recording of at most 24 hours");
        return start(device,((Number)row.get("channel")).intValue(),quality,new Playback(resource,from,to,((Number)row.get("storage_type")).intValue(),false));
    }
    private View start(UUID device,int channel,String quality,Playback playback){
        if(!properties.enabled())throw new BadRequestException("Live video service is disabled");
        var identity=identities.require(device,PlatformCapability.DEVICE_READ);
        if(channel<1||channel>32||!Set.of("SD","HD").contains(quality))throw new BadRequestException("Choose a valid channel and SD or HD");
        Integer max=jdbc.queryForObject("SELECT max_video_channels FROM video_recorders WHERE device_id=?",Integer.class,device);if(max!=null&&channel>max)throw new BadRequestException("Channel exceeds recorder capability");
        UUID actor=CurrentUser.userId();
        UUID viewer=tx.execute(status->{
            jdbc.queryForList("SELECT id FROM video_live_budget WHERE id=1 FOR UPDATE");identities.validate(identity);
            if(cabin!=null&&cabin.getIfAvailable()!=null&&cabin.getObject().busy(device,channel))throw new BadRequestException("Close this channel's cabin audio session before starting video");
            if(stops!=null&&stops.getIfAvailable()!=null&&stops.getObject().pending(identity,channel))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Previous recorder session is closing; wait for its stop acknowledgement or reconnect the recorder");
            if(playback!=null&&jdbc.queryForObject("SELECT count(*) FROM video_recording_resources r JOIN video_recorder_commands c ON c.id=r.command_id WHERE r.id=? AND c.device_id=? AND c.organisation_id=? AND c.credential_version=? AND c.status IN ('ACCEPTED','COMPLETED')",Integer.class,playback.resource(),device,identity.organisation(),identity.version())!=1)throw new NotFoundException("Recording permission changed");
            var active=jdbc.queryForList("SELECT * FROM video_live_streams WHERE device_id=? AND channel=? AND ended_at IS NULL",device,channel);UUID streamId;
            if(active.isEmpty()){
                int global=jdbc.queryForObject("SELECT count(*) FROM video_live_streams WHERE ended_at IS NULL",Integer.class);
                int organisation=jdbc.queryForObject("SELECT count(*) FROM video_live_streams WHERE organisation_id=? AND ended_at IS NULL",Integer.class,identity.organisation());
                if(global>=properties.globalLimit()||organisation>=properties.organisationLimit())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"Concurrent video stream limit reached");
                streamId=UUID.randomUUID();jdbc.update("INSERT INTO video_live_streams(id,device_id,organisation_id,credential_version,channel,quality,state) VALUES(?,?,?,?,?,?,'QUEUED')",streamId,device,identity.organisation(),identity.version(),channel,quality);
                if(playback!=null){if(identity.boundary()!=null&&playback.start().isBefore(identity.boundary()))throw new NotFoundException("Recording predates the vehicle assignment");jdbc.update("UPDATE video_live_streams SET playback_resource_id=?,playback_start=?,playback_end=?,playback_storage=? WHERE id=?",playback.resource(),Timestamp.from(playback.start()),Timestamp.from(playback.end()),playback.storage(),streamId);}
            }else{
                var stream=stream(active.get(0));if(stream.version()!=identity.version()||!stream.organisation().equals(identity.organisation()))throw new BadRequestException("Previous recorder session is closing; retry shortly");
                if(!Objects.equals(stream.playback()==null?null:stream.playback().resource(),playback==null?null:playback.resource()))throw new BadRequestException("Close this channel's current viewers before switching between live video and recordings");
                if(!stream.quality().equals(quality))throw new BadRequestException("Close this channel's viewers before changing video quality");
                if("FAILED".equals(stream.state()))throw new BadRequestException("Close the failed stream before retrying");streamId=stream.id();
            }
            var previous=jdbc.queryForList("SELECT id FROM video_live_viewers WHERE stream_id=? AND actor_id=? AND closed_at IS NULL AND expires_at>?",streamId,actor,Timestamp.from(Instant.now()));
            if(!previous.isEmpty())return (UUID)previous.get(0).get("id");
            if(jdbc.queryForObject("SELECT count(*) FROM video_live_viewers WHERE closed_at IS NULL AND expires_at>?",Integer.class,Timestamp.from(Instant.now()))>=64||jdbc.queryForObject("SELECT count(*) FROM video_live_viewers WHERE stream_id=? AND closed_at IS NULL AND expires_at>?",Integer.class,streamId,Timestamp.from(Instant.now()))>=16)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"Concurrent video viewer limit reached");
            UUID id=UUID.randomUUID();jdbc.update("INSERT INTO video_live_viewers(id,stream_id,actor_id,expires_at) VALUES(?,?,?,?)",id,streamId,actor,Timestamp.from(Instant.now().plusSeconds(45)));
            jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_LIVE_START',?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),actor,device,"{\"viewer\":\""+id+"\",\"channel\":"+channel+"}");return id;
        });return view(viewer,true);
    }
    public View view(UUID viewer,boolean heartbeat){
        var previous=jdbc.queryForList("SELECT stream_id FROM video_live_viewers WHERE id=? AND actor_id=?",viewer,CurrentUser.userId());
        if(!previous.isEmpty()){var source=jdbc.queryForMap("SELECT * FROM video_live_streams WHERE id=?",previous.get(0).get("stream_id"));if(Boolean.TRUE.equals(source.get("playback_finished"))&&source.get("ended_at")!=null){var done=stream(source);var identity=identities.require(done.device(),PlatformCapability.DEVICE_READ);if(identity.version()!=done.version()||!identity.organisation().equals(done.organisation()))throw new NotFoundException("Playback session is unavailable");return new View(viewer,done.id(),done.device(),done.channel(),done.quality(),"COMPLETED",null,"",Instant.now());}}
        var row=viewer(viewer);UUID actor=CurrentUser.userId();Stream stream=get((UUID)row.get("stream_id"));identities.require(stream.device(),PlatformCapability.DEVICE_READ);
        if(heartbeat)jdbc.update("UPDATE video_live_viewers SET expires_at=? WHERE id=? AND closed_at IS NULL",Timestamp.from(Instant.now().plusSeconds(45)),viewer);
        return new View(viewer,stream.id(),stream.device(),stream.channel(),stream.quality(),stream.playback()!=null&&stream.playback().paused()?"PAUSED":stream.state(),stream.error(),tokens.issue(viewer,actor,Instant.now().getEpochSecond()),heartbeat?Instant.now().plusSeconds(45):instant(row.get("expires_at")));
    }
    private Map<String,Object> viewer(UUID viewer){
        var rows=jdbc.queryForList("SELECT * FROM video_live_viewers WHERE id=? AND actor_id=? AND closed_at IS NULL AND expires_at>?",viewer,CurrentUser.userId(),Timestamp.from(Instant.now()));
        if(rows.isEmpty())throw new NotFoundException("Live viewing session not found");return rows.get(0);
    }
    public Stream authorise(UUID viewer,String token){
        if(!tokens.valid(token,viewer,CurrentUser.userId(),Instant.now().getEpochSecond()))throw new org.springframework.security.access.AccessDeniedException("Video link expired; refresh the viewing session");
        var row=viewer(viewer);Stream stream=get((UUID)row.get("stream_id"));var identity=identities.require(stream.device(),PlatformCapability.DEVICE_READ);
        if(identity.version()!=stream.version()||!identity.organisation().equals(stream.organisation())||Set.of("FAILED","STOPPED").contains(stream.state()))throw new NotFoundException("Live stream is no longer available");return stream;
    }
    public void stop(UUID viewer){
        UUID streamId=tx.execute(status->{var rows=jdbc.queryForList("SELECT * FROM video_live_viewers WHERE id=? AND actor_id=?",viewer,CurrentUser.userId());if(rows.isEmpty())throw new NotFoundException("Live viewing session not found");var stream=get((UUID)rows.get(0).get("stream_id"));identities.require(stream.device(),PlatformCapability.DEVICE_READ);
            int changed=jdbc.update("UPDATE video_live_viewers SET closed_at=CURRENT_TIMESTAMP WHERE id=? AND closed_at IS NULL",viewer);if(changed>0)jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_LIVE_STOP',?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),CurrentUser.userId(),stream.device(),"{\"viewer\":\""+viewer+"\"}");if(!hasViewers(stream.id()))ended(stream.id());return stream.id();});
        if(stops!=null&&stops.getIfAvailable()!=null)stops.getObject().dispatch(streamId);
    }
    Stream playbackControl(UUID viewer){
        var row=viewer(viewer);var stream=get((UUID)row.get("stream_id"));var identity=identities.require(stream.device(),PlatformCapability.DEVICE_READ);
        if(stream.playback()==null||identity.version()!=stream.version()||!identity.organisation().equals(stream.organisation())||Set.of("FAILED","STOPPED").contains(stream.state()))throw new NotFoundException("Playback session is unavailable");
        if(jdbc.queryForObject("SELECT count(*) FROM video_live_viewers WHERE stream_id=? AND actor_id<>? AND closed_at IS NULL AND expires_at>?",Integer.class,stream.id(),CurrentUser.userId(),Timestamp.from(Instant.now()))>0)throw new BadRequestException("Playback controls require other operators to close their viewers");return stream;
    }
    void paused(UUID stream,boolean paused){jdbc.update("UPDATE video_live_streams SET playback_paused=?,last_start_at=CURRENT_TIMESTAMP,last_frame_at=NULL WHERE id=? AND ended_at IS NULL",paused,stream);}
    void played(UUID stream,long millis){jdbc.update("UPDATE video_live_streams SET playback_played_ms=? WHERE id=? AND ended_at IS NULL",millis,stream);}
    void seeked(UUID stream,Instant end,Instant seek){jdbc.update("UPDATE video_live_streams SET playback_played_ms=0,playback_remaining_ms=? WHERE id=? AND ended_at IS NULL",Duration.between(seek,end).toMillis(),stream);}
    boolean playbackComplete(Stream stream){if(stream.playback()==null)return false;var row=jdbc.queryForMap("SELECT playback_played_ms,playback_remaining_ms FROM video_live_streams WHERE id=?",stream.id());long duration=row.get("playback_remaining_ms")==null?Duration.between(stream.playback().start(),stream.playback().end()).toMillis():((Number)row.get("playback_remaining_ms")).longValue();return ((Number)row.get("playback_played_ms")).longValue()>=Math.max(1,duration-Math.min(2000,Math.max(500,duration/20)));}
    void completed(UUID stream){tx.executeWithoutResult(status->{jdbc.update("UPDATE video_live_streams SET playback_finished=true WHERE id=? AND playback_resource_id IS NOT NULL AND ended_at IS NULL",stream);ended(stream);});}
    Stream get(UUID id){var rows=jdbc.queryForList("SELECT * FROM video_live_streams WHERE id=?",id);if(rows.isEmpty())throw new NotFoundException("Live stream not found");return stream(rows.get(0));}
    Stream admitted(UUID device,int channel){
        var rows=jdbc.queryForList("SELECT s.* FROM video_live_streams s WHERE device_id=? AND channel=? AND ended_at IS NULL AND state IN ('STARTING','PLAYING','RECOVERING') AND EXISTS(SELECT 1 FROM video_live_viewers v WHERE v.stream_id=s.id AND v.closed_at IS NULL AND v.expires_at>?)",device,channel,Timestamp.from(Instant.now()));
        if(rows.size()!=1)throw new IllegalArgumentException("Recorder media has no viewing admission");var stream=stream(rows.get(0));var identity=identities.transport(device);if(stream.version()!=identity.version()||!stream.organisation().equals(identity.organisation()))throw new IllegalArgumentException("Recorder media ownership changed");return stream;
    }
    List<Stream> active(){return jdbc.queryForList("SELECT * FROM video_live_streams WHERE ended_at IS NULL ORDER BY created_at,id").stream().map(VideoLiveSessions::stream).toList();}
    boolean hasViewers(UUID id){return jdbc.queryForObject("SELECT count(*) FROM video_live_viewers WHERE stream_id=? AND closed_at IS NULL AND expires_at>?",Integer.class,id,Timestamp.from(Instant.now()))>0;}
    void state(UUID id,String state,String error){jdbc.update("UPDATE video_live_streams SET state=?,error=? WHERE id=? AND ended_at IS NULL",state,error,id);}
    void started(UUID id){jdbc.update("UPDATE video_live_streams SET state='STARTING',attempts=attempts+1,last_start_at=CURRENT_TIMESTAMP,last_frame_at=NULL,error=NULL WHERE id=? AND ended_at IS NULL",id);}
    void ended(UUID id){tx.executeWithoutResult(status->{jdbc.queryForList("SELECT id FROM video_live_budget WHERE id=1 FOR UPDATE");var stream=get(id);if(!"STOPPED".equals(stream.state())&&stops!=null&&stops.getIfAvailable()!=null)stops.getObject().prepare(stream);jdbc.update("UPDATE video_live_streams SET state='STOPPED',ended_at=CURRENT_TIMESTAMP WHERE id=? AND ended_at IS NULL",id);jdbc.update("UPDATE video_live_viewers SET closed_at=CURRENT_TIMESTAMP WHERE stream_id=? AND closed_at IS NULL",id);});}
    void received(UUID id,long bytes){jdbc.update("UPDATE video_live_streams SET last_frame_at=CURRENT_TIMESTAMP,received_bytes=received_bytes+? WHERE id=? AND ended_at IS NULL",bytes,id);}
    void resource(UUID viewer,String path){jdbc.update("UPDATE video_live_viewers SET whep_resource=? WHERE id=? AND actor_id=? AND closed_at IS NULL",path,viewer,CurrentUser.userId());}
    String resource(UUID viewer){return (String)viewer(viewer).get("whep_resource");}
    UUID hlsSession(UUID viewer){return (UUID)viewer(viewer).get("hls_session");}
    void hlsSession(UUID viewer,UUID session){jdbc.update("UPDATE video_live_viewers SET hls_session=? WHERE id=? AND actor_id=? AND closed_at IS NULL",session,viewer,CurrentUser.userId());}
    void reserveResource(UUID viewer){viewer(viewer);if(jdbc.update("UPDATE video_live_viewers SET whep_resource='NEGOTIATING' WHERE id=? AND actor_id=? AND closed_at IS NULL AND whep_resource IS NULL",viewer,CurrentUser.userId())!=1)throw new BadRequestException("A video negotiation is already active");}
}
