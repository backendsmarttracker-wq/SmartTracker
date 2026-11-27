package com.trackpro.telemetry;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ingest marks a device Online on every report, but nothing used to mark it Offline again, so tables showed
 * long-silent trackers as Online. Once a minute, devices with no report for 15 minutes (the same window the
 * live map uses) become Offline; their next report sets them Online again.
 */
@Component
public class DeviceConnectivitySweep {
    private static final Logger log = LoggerFactory.getLogger(DeviceConnectivitySweep.class);
    static final Duration ONLINE_WINDOW = Duration.ofMinutes(15);
    private final JdbcTemplate jdbc;

    public DeviceConnectivitySweep(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Scheduled(fixedDelayString = "PT60S", initialDelayString = "PT45S")
    public void scheduled() {
        int changed = sweep(Instant.now());
        if (changed > 0) log.info("Marked {} silent device(s) Offline", changed);
    }

    /** Marks Online devices without a report since {@code now - 15 min} as Offline; returns how many changed. */
    public int sweep(Instant now) {
        Timestamp cutoff = Timestamp.from(now.minus(ONLINE_WINDOW));
        return jdbc.update("""
            UPDATE devices SET status = 'Offline'
             WHERE status = 'Online'
               AND (last_communication_at IS NULL OR last_communication_at < ?)
               AND NOT EXISTS (SELECT 1 FROM device_latest_state s WHERE s.device_id = devices.id AND s.received_at >= ?)
            """, cutoff,cutoff);
    }
}
