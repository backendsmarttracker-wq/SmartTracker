package com.trackpro.alert.scheduler;

import com.trackpro.alert.*;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.*;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.service.SqlInstant;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** A communicating tracker can still have an old GPS fix. Its position clock is never refreshed by heartbeats. */
@Component
public class StaleGpsScheduler {
    private final JdbcTemplate jdbc;private final DeviceRepository devices;private final AlertRuleConfig rules;
    private final AlertRuleStateStore state;private final AlertService alerts;private final com.trackpro.licensing.DeviceLicenceGate licences;
    private UUID cursor=new UUID(0,0);
    public StaleGpsScheduler(JdbcTemplate jdbc,DeviceRepository devices,AlertRuleConfig rules,AlertRuleStateStore state,AlertService alerts,com.trackpro.licensing.DeviceLicenceGate licences){this.jdbc=jdbc;this.devices=devices;this.rules=rules;this.state=state;this.alerts=alerts;this.licences=licences;}
    @Scheduled(fixedDelayString="PT60S",initialDelayString="PT60S")
    public void check(){
        Instant now=Instant.now();
        var ids=jdbc.queryForList("SELECT id FROM devices WHERE archived_at IS NULL AND id>? AND lower(device_type)<>'fuel sensor' ORDER BY id LIMIT 200",UUID.class,cursor);
        if(ids.isEmpty()){cursor=new UUID(0,0);return;}
        var allowed=licences.permitted(ids,"control");
        for(UUID id:ids){cursor=id;var device=devices.findById(id).orElse(null);
            if(device==null||device.getLastCommunicationAt()==null||device.getLastCommunicationAt().isBefore(now.minusSeconds(900))||!allowed.contains(id)||!rules.enabled(device,AlertType.GPS_SIGNAL_LOSS))continue;
            Instant boundary=device.getDataVisibleFrom()==null?Instant.EPOCH:device.getDataVisibleFrom();
            var fixes=jdbc.queryForList("SELECT event_time FROM telemetry_events WHERE device_id=? AND latitude IS NOT NULL AND longitude IS NOT NULL AND gps_fix IS DISTINCT FROM false AND event_time<=? AND event_time>=? ORDER BY event_time DESC,received_at DESC,id DESC LIMIT 1",id,Timestamp.from(now),Timestamp.from(boundary));
            Instant fix=fixes.isEmpty()?(device.getDataVisibleFrom()==null?device.getCreatedAt():device.getDataVisibleFrom()):SqlInstant.read(fixes.get(0).get("event_time"));
            double minutes=rules.threshold(device,AlertType.GPS_SIGNAL_LOSS,"minutes").orElse(5);
            String key="gps-stale:"+id+":fix";
            if(fix==null||Duration.between(fix,now).toSeconds()<minutes*60)continue;
            if(fix.toString().equals(state.get(key))){state.put(key,fix.toString(),Duration.ofDays(2));continue;}
            boolean created=alerts.fire(AlertEvent.builder().deviceId(id).imei(device.getImei()).orgId(device.getOrganisation()==null?null:device.getOrganisation().getId())
                .alertType(AlertType.GPS_SIGNAL_LOSS).severity(AlertSeverity.MEDIUM).alertTime(now).durationSeconds(Duration.between(fix,now).getSeconds())
                .message("Tracker is communicating, but its GPS fix is stale. Check antenna position and satellite reception.").build());
            if(created)state.put(key,fix.toString(),Duration.ofDays(2));
        }
    }
}
