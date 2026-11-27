package com.trackpro.telemetry;

import com.trackpro.model.DeviceEntity;
import java.sql.Timestamp;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** One accepted-position boundary for live state, history geometry, trips and spatial alerts. */
@Service
public class GpsQualityPolicy {
    private final JdbcTemplate jdbc;
    public GpsQualityPolicy(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public DeviceFrame filter(DeviceEntity device,DeviceFrame frame){
        if(frame.latitude()==null||frame.longitude()==null)return frame;
        boolean suspect=Boolean.FALSE.equals(frame.gpsFix())||(frame.latitude()==0&&frame.longitude()==0)
            ||frame.satellites()!=null&&frame.satellites()<3||frame.accuracyM()!=null&&(frame.accuracyM()<0||frame.accuracyM()>200)
            ||frame.speedKph()!=null&&(frame.speedKph()<0||frame.speedKph()>250);
        if(!suspect&&frame.eventTime()!=null){
            var previous=jdbc.queryForList("""
                SELECT latitude,longitude,event_time FROM telemetry_events WHERE device_id=? AND event_time<?
                  AND latitude IS NOT NULL AND longitude IS NOT NULL AND gps_fix IS DISTINCT FROM false
                  ORDER BY event_time DESC,received_at DESC,id DESC LIMIT 1
                """,device.getId(),Timestamp.from(frame.eventTime()));
            if(!previous.isEmpty()){
                var p=previous.get(0);double seconds=(frame.eventTime().toEpochMilli()-com.trackpro.service.SqlInstant.read(p.get("event_time")).toEpochMilli())/1000d;
                suspect=seconds>0&&seconds<=300&&distance(((Number)p.get("latitude")).doubleValue(),((Number)p.get("longitude")).doubleValue(),frame.latitude(),frame.longitude())>seconds*250/3.6;
            }
        }
        if(!suspect)return frame;
        // Keep the raw packet and hardware readings as evidence; suspect geometry cannot drive spatial engines.
        return new DeviceFrame(frame.imei(),frame.eventTime(),null,null,null,null,null,null,frame.satellites(),frame.ignition(),
            frame.voltageMv(),frame.gsmSignal(),frame.odometerM(),frame.fuelLevelPct(),frame.rawPayload(),frame.powerCut(),false,frame.alarm(),frame.lowInternalBattery());
    }
    public static double distance(double lat1,double lng1,double lat2,double lng2){
        double rad=Math.PI/180,dlat=(lat2-lat1)*rad,dlng=(lng2-lng1)*rad;
        double h=Math.pow(Math.sin(dlat/2),2)+Math.cos(lat1*rad)*Math.cos(lat2*rad)*Math.pow(Math.sin(dlng/2),2);
        return 12742000*Math.asin(Math.sqrt(Math.max(0,Math.min(1,h))));
    }
}
