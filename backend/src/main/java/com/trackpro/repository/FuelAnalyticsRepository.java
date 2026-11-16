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
          SELECT f.id, f.device_id, f.event_time, f.fuel_liters,
            LAG(f.fuel_liters) OVER (PARTITION BY f.device_id ORDER BY f.event_time, f.received_at, f.id) AS previous_liters,
            ROW_NUMBER() OVER (PARTITION BY f.device_id ORDER BY f.event_time, f.received_at, f.id) AS first_n,
            ROW_NUMBER() OVER (PARTITION BY f.device_id ORDER BY f.event_time DESC, f.received_at DESC, f.id DESC) AS last_n,
            GREATEST(5.0, COALESCE(d.tank_capacity_liters, 0) * 0.05) AS threshold_liters
          FROM fuel_readings f JOIN devices d ON d.id = f.device_id
          WHERE f.device_id IN (:ids) AND f.event_time >= :from AND f.event_time < :to AND (d.data_visible_from IS NULL OR f.event_time>=d.data_visible_from)
            AND f.fuel_liters IS NOT NULL AND f.fuel_liters >= 0
        )
        """;
    public static final String SUMMARY = SAMPLES + """
        SELECT device_id AS "deviceId", COUNT(*) AS "samples",
          MAX(CASE WHEN first_n = 1 THEN fuel_liters END) AS "firstLiters",
          MAX(CASE WHEN last_n = 1 THEN fuel_liters END) AS "lastLiters",
          SUM(CASE WHEN previous_liters IS NOT NULL AND fuel_liters - previous_liters >= threshold_liters THEN fuel_liters - previous_liters ELSE 0 END) AS "refuelLiters",
          SUM(CASE WHEN previous_liters IS NOT NULL AND previous_liters - fuel_liters >= threshold_liters THEN previous_liters - fuel_liters ELSE 0 END) AS "drainLiters"
        FROM samples GROUP BY device_id
        """;
    public static final String EVENTS = SAMPLES + """
        SELECT id, device_id AS "deviceId", event_time AS "eventTime", previous_liters AS "beforeLiters",
          fuel_liters AS "afterLiters", fuel_liters - previous_liters AS "changeLiters"
        FROM samples WHERE previous_liters IS NOT NULL AND ABS(fuel_liters - previous_liters) >= threshold_liters
        ORDER BY event_time DESC, id
        """;
    private final NamedParameterJdbcTemplate jdbc;
    public FuelAnalyticsRepository(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    public record Summary(UUID sensorId,long samples,Double firstLiters,Double lastLiters,double refuelLiters,double drainLiters){
        public Double usedLiters(){return samples<2?null:Math.max(0,firstLiters+refuelLiters-drainLiters-lastLiters);}
    }
    public record Event(UUID id,UUID sensorId,Instant time,double beforeLiters,double afterLiters,double changeLiters) {}
    private Map<String,Object> parameters(List<UUID> ids,Instant from,Instant to){return Map.of("ids",ids,"from",Timestamp.from(from),"to",Timestamp.from(to));}
    public List<Summary> summaries(List<UUID> ids,Instant from,Instant to){
        if(ids.isEmpty())return List.of();
        return jdbc.query(SUMMARY,parameters(ids,from,to),(row,index)->new Summary(row.getObject("deviceId",UUID.class),row.getLong("samples"),row.getDouble("firstLiters"),row.getDouble("lastLiters"),row.getDouble("refuelLiters"),row.getDouble("drainLiters")));
    }
    public List<Event> events(List<UUID> ids,Instant from,Instant to){
        if(ids.isEmpty())return List.of();
        var rows=jdbc.query(EVENTS+" LIMIT 10001",parameters(ids,from,to),(row,index)->new Event(row.getObject("id",UUID.class),row.getObject("deviceId",UUID.class),row.getTimestamp("eventTime").toInstant(),row.getDouble("beforeLiters"),row.getDouble("afterLiters"),row.getDouble("changeLiters")));
        if(rows.size()>10000)throw new com.trackpro.exception.BadRequestException("This synchronous fuel report supports at most 10000 events. Choose a shorter period or narrower account scope.");
        return rows;
    }
}
