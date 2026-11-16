package com.trackpro.service;

import com.trackpro.controller.DashboardMileageController.MileageRow;
import com.trackpro.exception.BadRequestException;
import com.trackpro.security.DeviceScope;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardMileageService {
    private final NamedParameterJdbcTemplate jdbc;private final DeviceScope scope;
    public DashboardMileageService(NamedParameterJdbcTemplate jdbc,DeviceScope scope){this.jdbc=jdbc;this.scope=scope;}
    @Transactional(readOnly=true)
    public Page<MileageRow> list(Instant from,Instant to,List<UUID> accounts,int page,int size,String search){
        if(from==null||to==null||!from.isBefore(to)||Duration.between(from,to).compareTo(Duration.ofDays(31))>0)
            throw new BadRequestException("Choose a period of at most 31 days with the start before the end");
        if(page<0||page>100000||size<1||size>100||search==null||search.length()>200)throw new BadRequestException("Invalid mileage list bounds");
        var params=scope.resolve(accounts).parameters().addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(to))
                .addValue("licenceNow",Timestamp.from(Instant.now())).addValue("size",size).addValue("offset",Math.multiplyExact(page,size))
                .addValue("search","%"+search.trim().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");
        String scoped="WITH RECURSIVE scoped(id,organisation_id,owner_user_id,device_type,gateway_device_id,data_visible_from,name,vehicle_plate) AS (SELECT d.id,d.organisation_id,d.owner_user_id,d.device_type,d.gateway_device_id,d.data_visible_from,d.name,d.vehicle_plate FROM devices d WHERE "+DeviceScope.predicate()+"""
            AND lower(coalesce(d.device_type,''))<>'fuel sensor'
            AND (lower(coalesce(d.device_type,''))<>'dashcam' OR d.gateway_device_id IS NULL)
            AND (lower(d.name) LIKE :search ESCAPE '!' OR lower(coalesce(d.vehicle_plate,'')) LIKE :search ESCAPE '!'))
            """+com.trackpro.licensing.ScopedLicenceSql.CTES;
        String licensed=com.trackpro.licensing.ScopedLicenceSql.permits("d","history");
        long total=jdbc.queryForObject(scoped+"SELECT count(*) FROM scoped d WHERE "+licensed,params,Long.class);
        var rows=jdbc.query(scoped+"""
            , samples(device_id,odometer_m,previous_m) AS (
              SELECT e.device_id,e.odometer_m,lag(e.odometer_m) OVER(PARTITION BY e.device_id ORDER BY e.event_time,e.received_at,e.id) AS previous_m
              FROM telemetry_events e JOIN scoped d ON d.id=e.device_id WHERE LICENCE_HISTORY AND e.event_time>=:from AND e.event_time<:to AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from) AND e.odometer_m IS NOT NULL AND e.odometer_m>=0
            ), mileage(device_id,samples,distance_m) AS (
              SELECT device_id,count(*) AS samples,sum(CASE WHEN previous_m IS NOT NULL AND odometer_m>=previous_m THEN odometer_m-previous_m ELSE 0 END) AS distance_m FROM samples GROUP BY device_id
            ), trip_counts(device_id,trips) AS (
              SELECT t.device_id,count(*) AS trips FROM trips t JOIN scoped d ON d.id=t.device_id WHERE LICENCE_HISTORY AND t.started_at>=:from AND t.started_at<:to AND (d.data_visible_from IS NULL OR t.started_at>=d.data_visible_from) GROUP BY t.device_id
            )
            SELECT d.id,d.vehicle_plate,d.name,d.organisation_id,
              CASE WHEN m.samples>=2 THEN CAST(m.distance_m AS DOUBLE PRECISION)/1000.0 ELSE NULL END AS distance_km,
              coalesce(m.samples,0) AS samples,coalesce(t.trips,0) AS trips
            FROM scoped d LEFT JOIN mileage m ON m.device_id=d.id LEFT JOIN trip_counts t ON t.device_id=d.id
            WHERE LICENCE_HISTORY ORDER BY distance_km DESC NULLS LAST,d.name,d.id LIMIT :size OFFSET :offset
            """.replace("LICENCE_HISTORY",licensed),params,(row,index)->new MileageRow(row.getObject("id",UUID.class),row.getString("vehicle_plate"),row.getString("name"),row.getObject("organisation_id",UUID.class),row.getObject("distance_km")==null?null:row.getDouble("distance_km"),row.getLong("trips"),row.getLong("samples")));
        return new PageImpl<>(rows,PageRequest.of(page,size),total);
    }
}
