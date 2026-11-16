package com.trackpro.telemetry;

import com.trackpro.model.TelemetryEvent;
import java.sql.Timestamp;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps device_latest_state equal to the newest stored report per device, ordered exactly like the
 * historical latest-report query: event_time, then received_at, then id. Callers hold the device's
 * ingestion lock, so the conditional update followed by insert-if-absent cannot race for one device.
 * Plain SQL keeps it identical on PostgreSQL and the embedded test database.
 */
@Component
public class DeviceLatestStateStore {
    private final NamedParameterJdbcTemplate jdbc;
    public DeviceLatestStateStore(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}

    @Transactional(propagation=Propagation.MANDATORY)
    public void record(TelemetryEvent event){
        var p=new MapSqlParameterSource()
            .addValue("device",event.getDevice().getId()).addValue("event",event.getId())
            .addValue("eventTime",Timestamp.from(event.getEventTime())).addValue("receivedAt",Timestamp.from(event.getReceivedAt()))
            .addValue("latitude",event.getLatitude()).addValue("longitude",event.getLongitude())
            .addValue("speed",event.getSpeedKph()).addValue("heading",event.getHeadingDeg())
            .addValue("satellites",event.getSatellites()).addValue("ignition",event.getIgnition())
            .addValue("voltage",event.getVoltageMv()).addValue("gpsFix",event.getGpsFix());
        int updated=jdbc.update("""
            UPDATE device_latest_state SET event_id=:event,event_time=:eventTime,received_at=:receivedAt,latitude=:latitude,longitude=:longitude,
              speed_kph=:speed,heading_deg=:heading,satellites=:satellites,ignition=:ignition,voltage_mv=:voltage,gps_fix=:gpsFix
            WHERE device_id=:device AND (event_time<:eventTime OR (event_time=:eventTime AND (received_at<:receivedAt
              OR (received_at=:receivedAt AND event_id<:event))))
            """,p);
        if(updated>0)return;
        jdbc.update("""
            INSERT INTO device_latest_state(device_id,event_id,event_time,received_at,latitude,longitude,speed_kph,heading_deg,satellites,ignition,voltage_mv,gps_fix)
            SELECT :device,:event,:eventTime,:receivedAt,:latitude,:longitude,:speed,:heading,:satellites,:ignition,:voltage,:gpsFix
            WHERE NOT EXISTS (SELECT 1 FROM device_latest_state WHERE device_id=:device)
            """,p);
    }
}
