package com.trackpro.service;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.dto.telemetry.FuelReadingDto;
import com.trackpro.licensing.DeviceLicenceGate;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly=true)
public class FuelSensorWorkspaceService {
    private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;private final NamedParameterJdbcTemplate jdbc;
    public FuelSensorWorkspaceService(DeviceDirectoryService directory,DeviceLicenceGate licences,NamedParameterJdbcTemplate jdbc){this.directory=directory;this.licences=licences;this.jdbc=jdbc;}
    public record Sensor(DeviceDto sensor,FuelReadingDto reading,String readingState){}
    public Page<Sensor> page(Pageable page,String search,List<UUID> selected){
        var sensors=directory.page(page,search,selected,"sensors");
        var ids=sensors.getContent().stream().map(DeviceDto::id).toList();var allowed=licences.permitted(ids,"fuel");
        var latest=new HashMap<UUID,FuelReadingDto>();
        if(!allowed.isEmpty())for(var reading:jdbc.query("""
            SELECT f.* FROM fuel_readings f WHERE f.id IN (
              SELECT (SELECT newest.id FROM fuel_readings newest WHERE newest.device_id=d.id AND (d.data_visible_from IS NULL OR newest.event_time>=d.data_visible_from)
                ORDER BY newest.event_time DESC,newest.received_at DESC,newest.id DESC LIMIT 1)
              FROM devices d WHERE d.id IN (:ids))
            """,Map.of("ids",allowed),(row,index)->new FuelReadingDto(row.getObject("id",UUID.class),row.getObject("device_id",UUID.class),row.getTimestamp("event_time").toInstant(),row.getTimestamp("received_at").toInstant(),row.getObject("fuel_level_pct",Double.class),row.getObject("fuel_liters",Double.class),row.getObject("temperature_c",Double.class),row.getString("tank_id"),row.getObject("raw_level",Integer.class),row.getObject("sensor_battery_mv",Integer.class),row.getString("sensor_mac"))))latest.put(reading.deviceId(),reading);
        Instant now=Instant.now();
        return sensors.map(sensor->{var reading=latest.get(sensor.id());String state=!allowed.contains(sensor.id())?"Unlicensed":reading==null?"Not reported":reading.receivedAt().isAfter(now.minusSeconds(300))&&!reading.receivedAt().isAfter(now.plusSeconds(30))?"Reporting":"Stale";return new Sensor(sensor,reading,state);});
    }
}
