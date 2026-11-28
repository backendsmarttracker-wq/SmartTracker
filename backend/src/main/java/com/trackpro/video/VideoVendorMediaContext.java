package com.trackpro.video;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
@Service
public class VideoVendorMediaContext {
    private final JdbcTemplate jdbc;
    public VideoVendorMediaContext(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public VideoEvidenceContext.Context find(VideoLocalFiles.Local file,UUID organisation){var rows=jdbc.queryForList("SELECT event_id,retention_class,captured_at FROM video_vendor_media WHERE media_id=? AND device_id=? AND organisation_id=?",file.id(),file.device(),organisation);if(rows.isEmpty())return null;var row=rows.get(0);return new VideoEvidenceContext.Context((UUID)row.get("event_id"),VideoMediaPolicy.Retention.valueOf((String)row.get("retention_class")),VideoVendorService.at(row.get("captured_at")));}
}
