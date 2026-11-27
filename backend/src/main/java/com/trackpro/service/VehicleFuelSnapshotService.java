package com.trackpro.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Vehicle litres and percentage describe every configured tank, never just the newest tank. */
@Service
public class VehicleFuelSnapshotService {
    public record Snapshot(Double fuelLevelPct,Double fuelLiters,Double tankCapacityLiters,int sensorCount,
                           boolean complete,boolean stale,String state,Instant eventTime,Instant receivedAt){}
    private final NamedParameterJdbcTemplate jdbc;
    /** Shared by the map and the account-wide dashboard; predicate is an internal SQL fragment. */
    public static String readingsSql(String predicate){
        String columns="g.id AS vehicle,d.id,d.tank_capacity_liters,CASE WHEN f.fuel_liters>=0 AND f.fuel_liters<100000000 AND (d.tank_capacity_liters IS NULL OR f.fuel_liters<=d.tank_capacity_liters) THEN f.fuel_liters WHEN f.fuel_liters IS NULL AND f.fuel_level_pct BETWEEN 0 AND 100 AND d.tank_capacity_liters>0 THEN f.fuel_level_pct*d.tank_capacity_liters/100.0 ELSE NULL END AS fuel_liters,f.fuel_level_pct,f.event_time,f.received_at";
        String latest=" LEFT JOIN fuel_readings f ON f.id=(SELECT n.id FROM fuel_readings n WHERE n.device_id=d.id AND (d.data_visible_from IS NULL OR n.event_time>=d.data_visible_from) AND (g.data_visible_from IS NULL OR n.event_time>=g.data_visible_from) AND (d.fuel_configuration_at IS NULL OR n.event_time>=d.fuel_configuration_at) ORDER BY n.event_time DESC,n.received_at DESC,n.id DESC LIMIT 1) ";
        return "SELECT "+columns+" FROM devices g JOIN devices d ON d.gateway_device_id=g.id "+latest+
            " WHERE "+predicate+" AND d.archived_at IS NULL AND g.archived_at IS NULL AND d.organisation_id=g.organisation_id AND lower(d.device_type)='fuel sensor'"+
            " UNION ALL SELECT "+columns+" FROM devices g JOIN devices d ON d.id=g.id "+latest+
            " WHERE "+predicate+" AND g.archived_at IS NULL AND (g.tank_capacity_liters>0 OR EXISTS(SELECT 1 FROM fuel_readings own WHERE own.device_id=g.id)) AND NOT EXISTS(SELECT 1 FROM devices child WHERE child.gateway_device_id=g.id AND child.archived_at IS NULL AND child.organisation_id=g.organisation_id AND lower(child.device_type)='fuel sensor')";
    }
    public VehicleFuelSnapshotService(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    @Transactional(readOnly=true)
    public Map<UUID,Snapshot> snapshots(List<UUID> vehicles,Set<UUID> entitled){
        if(vehicles.size()>200)throw new IllegalArgumentException("Snapshot supports 200 trackers per batch");
        var result=new HashMap<UUID,Snapshot>();for(var id:vehicles)result.put(id,new Snapshot(null,null,null,0,false,false,entitled.contains(id)?"NOT_CONFIGURED":"UNLICENSED",null,null));
        if(entitled.isEmpty())return result;
        var readings=jdbc.queryForList(readingsSql("g.id IN (:ids)"),Map.of("ids",entitled));
        var groups=new HashMap<UUID,List<Map<String,Object>>>();readings.forEach(row->groups.computeIfAbsent((UUID)row.get("vehicle"),key->new ArrayList<>()).add(row));
        Instant now=Instant.now();
        groups.forEach((vehicle,tanks)->{
            boolean complete=true,stale=false,capacityKnown=true;double liters=0,capacity=0;Instant at=null,received=null;
            for(var tank:tanks){
                Double tankCapacity=value(tank.get("tank_capacity_liters")),volume=value(tank.get("fuel_liters")),pct=value(tank.get("fuel_level_pct"));
                if(tankCapacity==null||tankCapacity<=0)capacityKnown=false;else capacity+=tankCapacity;
                if(volume==null||volume<0||tankCapacity!=null&&tankCapacity>0&&volume>tankCapacity)complete=false;else liters+=volume;
                Instant captured=tank.get("event_time")==null?null:SqlInstant.read(tank.get("event_time"));
                Instant arrived=tank.get("received_at")==null?null:SqlInstant.read(tank.get("received_at"));
                if(captured==null||arrived==null||captured.isBefore(now.minusSeconds(300))||arrived.isBefore(now.minusSeconds(300))||captured.isAfter(now.plusSeconds(30))||arrived.isAfter(now.plusSeconds(30)))stale=true;
                if(captured!=null&&(at==null||captured.isBefore(at)))at=captured;if(arrived!=null&&(received==null||arrived.isBefore(received)))received=arrived;
            }
            result.put(vehicle,new Snapshot(complete&&capacityKnown?liters*100/capacity:null,complete?liters:null,capacityKnown?capacity:null,tanks.size(),complete,stale,!complete?"INCOMPLETE":stale?"STALE":"READY",at,received));
        });return result;
    }
    private static Double value(Object value){return value instanceof Number n&&Double.isFinite(n.doubleValue())?n.doubleValue():null;}
}
