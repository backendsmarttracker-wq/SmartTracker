package com.trackpro.video;

import com.trackpro.service.SqlInstant;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Recover trusted event/retention context from the admitted transfer, never from its filename. */
@Service
public class VideoEvidenceContext {
    public record Context(UUID event,VideoMediaPolicy.Retention retention,Instant captured){}
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<VideoVendorMediaContext> vendor;
    public VideoEvidenceContext(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public Context resolve(VideoLocalFiles.Local file,UUID organisation){
        var alarms=jdbc.queryForList("SELECT r.event_id,r.retention_class,r.captured_at FROM video_attachment_files f JOIN video_evidence_requests r ON r.command_id=f.command_id WHERE f.media_id=? AND r.device_id=? AND r.organisation_id=?",file.id(),file.device(),organisation);
        if(!alarms.isEmpty()){var row=alarms.get(0);return new Context((UUID)row.get("event_id"),VideoMediaPolicy.Retention.valueOf((String)row.get("retention_class")),row.get("captured_at")==null?null:SqlInstant.read(row.get("captured_at")));}
        if(vendor!=null&&vendor.getIfAvailable()!=null){var found=vendor.getObject().find(file,organisation);if(found!=null)return found;}
        var recordings=jdbc.queryForList("SELECT r.event_id,r.retention_class,r.captured_at FROM video_recording_files f JOIN video_recording_requests r ON r.id=f.request_id WHERE f.media_id=? AND r.device_id=? AND r.organisation_id=?",file.id(),file.device(),organisation);if(!recordings.isEmpty()){var row=recordings.get(0);return new Context((UUID)row.get("event_id"),row.get("retention_class")==null?VideoMediaPolicy.Retention.ROUTINE:VideoMediaPolicy.Retention.valueOf((String)row.get("retention_class")),row.get("captured_at")==null?null:SqlInstant.read(row.get("captured_at")));}
        return new Context(null,VideoMediaPolicy.Retention.ALARM,null);
    }
}
