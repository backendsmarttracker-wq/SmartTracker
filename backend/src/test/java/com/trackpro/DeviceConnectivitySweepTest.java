package com.trackpro;

import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.telemetry.DeviceConnectivitySweep;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Silent devices drop to Offline after 15 minutes; recent reporters and non-Online states are left alone. */
@SpringBootTest @ActiveProfiles("test")
class DeviceConnectivitySweepTest {
    @Autowired DeviceConnectivitySweep sweep;
    @Autowired DeviceRepository devices;
    @Autowired JdbcTemplate jdbc;

    UUID device(String status, Duration sinceLastReport) {
        var row = new DeviceEntity();
        row.setImei("77" + String.format("%013d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10_000_000_000_000L)));
        row.setName("Sweep " + status);
        row.setStatus(status);
        UUID id = devices.saveAndFlush(row).getId();
        if (sinceLastReport != null) {
            Timestamp at = Timestamp.from(Instant.now().minus(sinceLastReport));
            jdbc.update("INSERT INTO device_latest_state(device_id,event_id,event_time,received_at) VALUES(?,?,?,?)", id, UUID.randomUUID(), at, at);
        }
        return id;
    }

    String status(UUID id) { return jdbc.queryForObject("SELECT status FROM devices WHERE id=?", String.class, id); }

    @Test void silentDevicesGoOfflineAndRecentReportersStayOnline() {
        UUID recent = device("Online", Duration.ofMinutes(2));
        UUID silent = device("Online", Duration.ofMinutes(40));
        UUID never = device("Online", null);
        UUID assigned = device("Assigned", Duration.ofDays(3));
        sweep.sweep(Instant.now());
        assertEquals("Online", status(recent));
        assertEquals("Offline", status(silent));
        assertEquals("Offline", status(never));
        assertEquals("Assigned", status(assigned), "only Online devices are changed");
    }
}
