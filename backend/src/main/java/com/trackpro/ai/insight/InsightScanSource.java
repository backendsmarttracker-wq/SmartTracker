package com.trackpro.ai.insight;

import com.trackpro.alert.AlertType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;

/** Background reads are bounded independently of the number of registered vehicles or events. */
@Service
public class InsightScanSource {
    public static final int BATCH_SIZE=100;
    private final NamedParameterJdbcTemplate jdbc;
    public InsightScanSource(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    public List<UUID> next(UUID after,boolean workOrders){
        String table=workOrders?"maintenance_records":"devices";
        String kind=workOrders?"":" AND lower(trim(coalesce(device_type,''))) NOT IN ('fuel sensor','dashcam')";
        // Table/column expressions are fixed internally; cursors are bound values.
        String cursor=after==null?"":" AND id>:after";
        return jdbc.queryForList("SELECT id FROM "+table+" WHERE 1=1"+kind+cursor+" ORDER BY id LIMIT 100",
                after==null?Map.of():Map.of("after",after),UUID.class);
    }
    public void lock(List<UUID> ids,boolean workOrders){
        if(ids.isEmpty())return;
        if(ids.size()>BATCH_SIZE)throw new IllegalArgumentException("Insight batches contain at most 100 records");
        jdbc.queryForList("SELECT id FROM "+(workOrders?"maintenance_records":"devices")+" WHERE id IN (:ids) ORDER BY id FOR UPDATE",Map.of("ids",ids),UUID.class);
    }
    public record AlertTotal(UUID deviceId,AlertType type,long count,String severity,Instant latest){}
    public List<AlertTotal> alerts(List<UUID> ids,Instant from,Instant to){
        if(ids.isEmpty())return List.of();
        if(ids.size()>BATCH_SIZE)throw new IllegalArgumentException("Insight batches contain at most 100 vehicles");
        return jdbc.query("""
            SELECT device_id,alert_type,count(*) AS event_count,max(alert_time) AS latest_at,
                max(CASE severity WHEN 'CRITICAL' THEN 4 WHEN 'HIGH' THEN 3 WHEN 'MEDIUM' THEN 2 ELSE 1 END) AS priority
            FROM device_alerts WHERE device_id IN (:ids) AND alert_time>=:from AND alert_time<=:to AND EXISTS (SELECT 1 FROM devices visible_device WHERE visible_device.id=device_id AND (visible_device.data_visible_from IS NULL OR alert_time>=visible_device.data_visible_from))
            GROUP BY device_id,alert_type
            """,new MapSqlParameterSource("ids",ids).addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(to)),
            (r,n)->new AlertTotal(r.getObject("device_id",UUID.class),AlertType.valueOf(r.getString("alert_type")),r.getLong("event_count"),
                    switch(r.getInt("priority")){case 4->"CRITICAL";case 3->"HIGH";case 2->"MEDIUM";default->"LOW";},r.getTimestamp("latest_at").toInstant()));
    }
}
