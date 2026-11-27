package com.trackpro.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Narrow, SELECT-only adapter to the gateway's arrival history; never reads its users or credentials. */
@Component
public class GatewayHistoryReader {
    public record Position(long id,long deviceId,String uniqueId,String protocol,Instant serverTime,Instant fixTime,
                           boolean valid,Double latitude,Double longitude,Double altitude,Double speed,Double course,
                           Double accuracy,JsonNode attributes) {}
    private final HikariDataSource pool;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public GatewayHistoryReader(ObjectMapper mapper,
            @Value("${trackpro.gateway.enabled:false}") boolean enabled,
            @Value("${trackpro.gateway.history-url:}") String url,
            @Value("${trackpro.gateway.history-user:}") String user,
            @Value("${trackpro.gateway.history-password:}") String password) {
        this.mapper=mapper;
        if(!enabled){pool=null;jdbc=null;return;}
        if(!url.startsWith("jdbc:postgresql:")||user.isBlank()||password.isBlank())
            throw new IllegalStateException("Gateway history requires a PostgreSQL URL and a dedicated read-only identity");
        var config=new HikariConfig();config.setJdbcUrl(url);config.setUsername(user);config.setPassword(password);
        config.setPoolName("gateway-history");config.setMaximumPoolSize(2);config.setMinimumIdle(0);
        config.setConnectionTimeout(3000);config.setValidationTimeout(2000);config.setReadOnly(true);
        config.setConnectionInitSql("SET statement_timeout = '5000ms'");
        // Never block application start-up on the gateway database: an unreachable gateway only pauses gateway intake.
        config.setInitializationFailTimeout(-1);
        pool=new HikariDataSource(config);jdbc=new JdbcTemplate(pool);jdbc.setQueryTimeout(5);
    }
    public boolean enabled(){return jdbc!=null;}
    public List<Position> page(long device,long after,Instant since,int limit){
        if(jdbc==null)throw new IllegalStateException("Gateway ingestion is disabled");
        if(limit<1||limit>500)throw new IllegalArgumentException("Invalid gateway page size");
        return jdbc.query("""
            SELECT p.id,p.deviceid,d.uniqueid,p.protocol,p.servertime,p.fixtime,p.valid,p.latitude,p.longitude,
                   p.altitude,p.speed,p.course,p.accuracy,p.attributes
              FROM tc_positions p JOIN tc_devices d ON d.id=p.deviceid
             WHERE p.deviceid=? AND p.id>? AND p.servertime>=? AND p.servertime<CURRENT_TIMESTAMP-INTERVAL '3 seconds'
             ORDER BY p.id LIMIT ?
            """,(row,index)->{
                try {
                    String raw=row.getString("attributes");
                    JsonNode attributes;
                    try{attributes=raw==null?mapper.createObjectNode():raw.length()>60000?mapper.createObjectNode().put("_gatewayRejected",true):mapper.readTree(raw);}
                    catch(java.io.IOException invalid){attributes=mapper.createObjectNode().put("_gatewayRejected",true);}
                    if(attributes==null||!attributes.isObject())attributes=mapper.createObjectNode().put("_gatewayRejected",true);
                    Timestamp serverTime=row.getTimestamp("servertime"),fixTime=row.getTimestamp("fixtime");
                    if(serverTime==null||fixTime==null){attributes=mapper.createObjectNode().put("_gatewayRejected",true);if(serverTime==null)serverTime=Timestamp.from(Instant.now());if(fixTime==null)fixTime=serverTime;}
                    return new Position(row.getLong("id"),row.getLong("deviceid"),row.getString("uniqueid"),row.getString("protocol"),
                        serverTime.toInstant(),fixTime.toInstant(),row.getBoolean("valid"),
                        row.getObject("latitude",Double.class),row.getObject("longitude",Double.class),row.getObject("altitude",Double.class),
                        row.getObject("speed",Double.class),row.getObject("course",Double.class),row.getObject("accuracy",Double.class),attributes);
                }catch(IllegalArgumentException invalid){throw new IllegalStateException("Invalid gateway history row",invalid);}
            },device,after,Timestamp.from(since),limit);
    }
    @PreDestroy public void close(){if(pool!=null)pool.close();}
}
