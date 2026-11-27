package com.trackpro.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FuelAnalyticsRepository {
    public static final String SAMPLES = """
        WITH samples AS (
          SELECT f.id, f.device_id, f.event_time, f.fuel_liters,d.organisation_id,d.data_visible_from AS visible_from,d.fuel_configuration_at,d.fuel_subtract_drains,
            MIN(f.event_time) OVER (PARTITION BY f.device_id) AS first_time,
            MAX(f.event_time) OVER (PARTITION BY f.device_id) AS last_time,
            LAG(f.fuel_liters) OVER (PARTITION BY f.device_id ORDER BY f.event_time, f.received_at, f.id) AS previous_liters,
            LAG(f.event_time) OVER (PARTITION BY f.device_id ORDER BY f.event_time, f.received_at, f.id) AS previous_time,
            ROW_NUMBER() OVER (PARTITION BY f.device_id ORDER BY f.event_time, f.received_at, f.id) AS first_n,
            ROW_NUMBER() OVER (PARTITION BY f.device_id ORDER BY f.event_time DESC, f.received_at DESC, f.id DESC) AS last_n,
            GREATEST(5.0, COALESCE(d.tank_capacity_liters, 0) * 0.05) AS threshold_liters
          FROM fuel_readings f JOIN devices d ON d.id = f.device_id
          WHERE f.device_id IN (:ids) AND f.event_time >= :from AND f.event_time < :to AND (d.data_visible_from IS NULL OR f.event_time>=d.data_visible_from)
        )
        """;
    public static final String SUMMARY = SAMPLES + """
        SELECT device_id AS "deviceId", COUNT(*) AS "samples",
          MAX(CASE WHEN first_n = 1 THEN fuel_liters END) AS "firstLiters",
          MAX(CASE WHEN last_n = 1 THEN fuel_liters END) AS "lastLiters",
          (SELECT COALESCE(SUM(e.volume_liters),0) FROM fuel_detections e WHERE e.device_id=samples.device_id AND e.event_time>samples.first_time AND e.event_time<=samples.last_time AND e.organisation_id=samples.organisation_id AND COALESCE(e.baseline_at,e.event_time)>=samples.first_time AND COALESCE(e.last_sample_at,e.event_time)<=samples.last_time AND e.status='CONFIRMED' AND e.event_type='REFUEL') AS "refuelLiters",
          (SELECT COALESCE(SUM(e.volume_liters),0) FROM fuel_detections e WHERE e.device_id=samples.device_id AND e.event_time>samples.first_time AND e.event_time<=samples.last_time AND e.organisation_id=samples.organisation_id AND COALESCE(e.baseline_at,e.event_time)>=samples.first_time AND COALESCE(e.last_sample_at,e.event_time)<=samples.last_time AND e.status='CONFIRMED' AND e.event_type='DRAIN') AS "drainLiters",
          fuel_subtract_drains AS "subtractDrains",
          CASE WHEN MAX(CASE WHEN previous_time IS NOT NULL AND event_time>previous_time+INTERVAL '5' MINUTE THEN 1 ELSE 0 END)=0
            AND MAX(CASE WHEN fuel_liters IS NULL OR fuel_liters<0 THEN 1 ELSE 0 END)=0
            AND MAX(CASE WHEN previous_liters IS NOT NULL AND ABS(fuel_liters-previous_liters)>=threshold_liters
              AND NOT EXISTS(SELECT 1 FROM fuel_detections transition WHERE transition.device_id=samples.device_id
                AND transition.organisation_id=samples.organisation_id AND transition.event_time>=samples.previous_time
                AND transition.event_time<=samples.event_time AND transition.status IN ('CONFIRMED','FALSE')) THEN 1 ELSE 0 END)=0
            AND (fuel_configuration_at IS NULL OR fuel_configuration_at<=:from OR fuel_configuration_at>=:to)
            AND NOT EXISTS(SELECT 1 FROM fuel_detections boundary WHERE boundary.device_id=samples.device_id AND boundary.organisation_id=samples.organisation_id AND boundary.status='CONFIRMED' AND boundary.event_time<=samples.last_time AND COALESCE(boundary.last_sample_at,boundary.event_time)>=samples.first_time AND (COALESCE(boundary.baseline_at,boundary.event_time)<samples.first_time OR COALESCE(boundary.last_sample_at,boundary.event_time)>samples.last_time))
            AND NOT EXISTS(SELECT 1 FROM fuel_detections pending WHERE pending.device_id=samples.device_id AND pending.event_time>=:from AND pending.event_time<:to AND pending.organisation_id=samples.organisation_id AND (samples.visible_from IS NULL OR pending.event_time>=samples.visible_from) AND pending.status IN ('PENDING','UNCONFIRMED')) THEN true ELSE false END AS "complete"
        FROM samples GROUP BY device_id,organisation_id,visible_from,first_time,last_time,fuel_configuration_at,fuel_subtract_drains
        """;
    public static final String EVENTS = """
        SELECT e.id,e.device_id AS "deviceId",e.event_time AS "eventTime",e.before_liters AS "beforeLiters",e.after_liters AS "afterLiters",
          CASE WHEN e.event_type='REFUEL' THEN e.volume_liters ELSE -e.volume_liters END AS "changeLiters",e.status
        FROM fuel_detections e JOIN devices d ON d.id=e.device_id WHERE e.device_id IN (:ids) AND e.event_time>=:from AND e.event_time<:to
          AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from) AND e.organisation_id=d.organisation_id
        ORDER BY e.event_time DESC,e.id
        """;
    private final NamedParameterJdbcTemplate jdbc;
    public FuelAnalyticsRepository(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    public record Summary(UUID sensorId,long samples,Double firstLiters,Double lastLiters,double refuelLiters,double drainLiters,boolean complete,boolean subtractDrains){
        public Summary(UUID id,long samples,Double first,Double last,double fills,double drains){this(id,samples,first,last,fills,drains,true,true);}
        public Summary(UUID id,long samples,Double first,Double last,double fills,double drains,boolean complete){this(id,samples,first,last,fills,drains,complete,true);}
        public Double usedLiters(){if(firstLiters==null||lastLiters==null)return null;double value=firstLiters+refuelLiters-(subtractDrains?drainLiters:0)-lastLiters;return samples<2||!complete||value<0?null:value;}
    }
    public record Event(UUID id,UUID sensorId,Instant time,double beforeLiters,double afterLiters,double changeLiters,String status) {}
    private Map<String,Object> parameters(List<UUID> ids,Instant from,Instant to){return Map.of("ids",ids,"from",Timestamp.from(from),"to",Timestamp.from(to),"openingBy",Timestamp.from(from.plusSeconds(300)),"closingFrom",Timestamp.from(to.minusSeconds(300)));}
    public List<Summary> summaries(List<UUID> ids,Instant from,Instant to){
        if(ids.isEmpty())return List.of();
        return jdbc.query(SUMMARY,parameters(ids,from,to),(row,index)->new Summary(row.getObject("deviceId",UUID.class),row.getLong("samples"),(Double)row.getObject("firstLiters"),(Double)row.getObject("lastLiters"),row.getDouble("refuelLiters"),row.getDouble("drainLiters"),row.getBoolean("complete"),row.getBoolean("subtractDrains")));
    }
    public List<Event> events(List<UUID> ids,Instant from,Instant to){
        if(ids.isEmpty())return List.of();
        var rows=jdbc.query(EVENTS+" LIMIT 10001",parameters(ids,from,to),(row,index)->new Event(row.getObject("id",UUID.class),row.getObject("deviceId",UUID.class),row.getTimestamp("eventTime").toInstant(),row.getDouble("beforeLiters"),row.getDouble("afterLiters"),row.getDouble("changeLiters"),row.getString("status")));
        if(rows.size()>10000)throw new com.trackpro.exception.BadRequestException("This synchronous fuel report supports at most 10000 events. Choose a shorter period or narrower account scope.");
        return rows;
    }
}
