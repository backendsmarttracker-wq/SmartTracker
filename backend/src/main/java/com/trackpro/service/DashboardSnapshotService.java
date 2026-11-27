package com.trackpro.service;

import com.trackpro.exception.UnauthorizedException;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Database aggregates keep dashboard counts independent of directory page sizes. */
@Service
public class DashboardSnapshotService {
    private final NamedParameterJdbcTemplate jdbc;private final DeviceScope scopes;private final WorkspaceAccessService access;
    /*
     * A computed snapshot is reused for a short, bounded period by the same resolved scope and permission set. Scope and
     * permissions are always resolved fresh first, so a changed account tree, role, module policy or session version takes
     * effect immediately; only the fleet figures may be up to the cache period old (shown by generatedAt). Measured on
     * PostgreSQL with 500 vehicles, each uncached snapshot runs four account-wide aggregates of about 0.4 s.
     */
    private record CacheKey(DeviceScope.Selection scope,WorkspaceAccessService.Snapshot permissions){}
    private record Cached(Snapshot value,long expiresAt){}
    private static final int CACHE_LIMIT=10_000;
    private final Map<CacheKey,Cached> cache=new java.util.concurrent.ConcurrentHashMap<>();
    private final long ttlMillis;private final java.time.Clock clock;
    /** No reuse: every request computes a fresh snapshot. */
    public DashboardSnapshotService(NamedParameterJdbcTemplate jdbc,DeviceScope scopes,WorkspaceAccessService access){this(jdbc,scopes,access,java.time.Duration.ZERO,java.time.Clock.systemUTC());}
    @org.springframework.beans.factory.annotation.Autowired
    public DashboardSnapshotService(NamedParameterJdbcTemplate jdbc,DeviceScope scopes,WorkspaceAccessService access,
            @org.springframework.beans.factory.annotation.Value("${trackpro.dashboard.snapshot-cache:PT10S}") java.time.Duration cache){this(jdbc,scopes,access,cache,java.time.Clock.systemUTC());}
    DashboardSnapshotService(NamedParameterJdbcTemplate jdbc,DeviceScope scopes,WorkspaceAccessService access,java.time.Duration cache,java.time.Clock clock){
        if(cache.isNegative()||cache.compareTo(java.time.Duration.ofSeconds(30))>0)throw new IllegalArgumentException("trackpro.dashboard.snapshot-cache must be between 0 and 30 seconds");
        this.jdbc=jdbc;this.scopes=scopes;this.access=access;this.ttlMillis=cache.toMillis();this.clock=clock;
    }
    private volatile Boolean postgres;
    /** PostgreSQL gets LATERAL latest-row joins (one index probe per row); the embedded test database lacks LATERAL and keeps the equivalent scalar form. */
    private boolean postgres(){
        Boolean known=postgres;
        if(known==null){
            known=Boolean.TRUE.equals(jdbc.getJdbcTemplate().execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)c->c.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT).contains("postgres")));
            postgres=known;
        }
        return known;
    }
    private String latest(String sql,String table,String alias,String inner,String columns){return postgres()?lateral(sql,table,alias,inner,columns):sql;}
    /** Rewrites "LEFT JOIN table alias ON alias.id=(SELECT x.id ... FETCH FIRST 1 ROW ONLY)" into LEFT JOIN LATERAL selecting the given columns. */
    static String lateral(String sql,String table,String alias,String inner,String columns){
        String head="LEFT JOIN "+table+" "+alias+" ON "+alias+".id=(SELECT "+inner+".id FROM "+table+" "+inner;
        int start=sql.indexOf(head);if(start<0)throw new IllegalStateException("Latest-row join not found for "+table);
        int end=sql.indexOf("FETCH FIRST 1 ROW ONLY)",start);if(end<0)throw new IllegalStateException("Latest-row join is not bounded for "+table);
        String body=sql.substring(start+head.length(),end);
        return sql.substring(0,start)+"LEFT JOIN LATERAL (SELECT "+columns+" FROM "+table+" "+inner+body+"FETCH FIRST 1 ROW ONLY) "+alias+" ON TRUE"+sql.substring(end+"FETCH FIRST 1 ROW ONLY)".length());
    }
    private static final String SCOPED="WITH RECURSIVE scoped(id,organisation_id,owner_user_id,device_type,gateway_device_id,data_visible_from,tank_capacity_liters,last_communication_at) AS (SELECT d.id,d.organisation_id,d.owner_user_id,d.device_type,d.gateway_device_id,d.data_visible_from,d.tank_capacity_liters,d.last_communication_at FROM devices d WHERE "+DeviceScope.fleetPredicate()+") "+com.trackpro.licensing.ScopedLicenceSql.CTES;
    private static final String VEHICLES="""
        , vehicles(id,organisation_id,owner_user_id,device_type,gateway_device_id,data_visible_from,tank_capacity_liters,last_communication_at) AS (SELECT * FROM scoped WHERE lower(coalesce(device_type,''))<>'fuel sensor'
            AND (lower(coalesce(device_type,''))<>'dashcam' OR gateway_device_id IS NULL))
        """;
    public record Motion(long moving,long idle,long stopped,long inactive){}
    /** onlineNoGps is the subset of online whose latest report has no usable position fix. */
    public record Fleet(long total,long reporting,long online,long offline,long neverReported,Double averageSpeedKph,Double averageVoltageV,Motion motion,long onlineNoGps){}
    public record Fuel(long vehicles,Double averagePercent,Double totalLitres,long lowFuel){}
    public record Drivers(long total,long scored){}
    public record Activity(UUID id,UUID deviceId,String message,String type,Instant alertTime,boolean acknowledged){}
    public record Snapshot(Instant generatedAt,Fleet fleet,Fuel fuel,Drivers drivers,Long cameras,long openAlerts,List<Activity> recentActivity){}
    @Transactional(readOnly=true)
    public Snapshot snapshot(List<UUID> selected){
        var scope=scopes.resolve(selected);var params=scope.parameters();Instant now=Instant.now();
        params.addValue("licenceNow",Timestamp.from(now)).addValue("freshAfter",Timestamp.from(now.minusSeconds(900))).addValue("now",Timestamp.from(now));
        var permissions=access.snapshot(scope.actor()).orElseThrow(()->new UnauthorizedException("Account unavailable"));
        if(!permissions.permits("/api/v1/dashboard/snapshot","GET"))throw new org.springframework.security.access.AccessDeniedException("Dashboard unavailable");
        var key=new CacheKey(scope,permissions);
        if(ttlMillis>0){var hit=cache.get(key);if(hit!=null&&hit.expiresAt()>clock.millis())return hit.value();}
        String base=SCOPED+VEHICLES;
        // Latest report per vehicle comes from device_latest_state (one row per device). Searching telemetry history per request
        // measured 3.5 s per call at 1 M positions on PostgreSQL and exhausted the connection pool.
        var totals=jdbc.queryForMap(base+"""
          SELECT count(*) AS total,
            coalesce(sum(CASE WHEN t.device_id IS NOT NULL THEN 1 ELSE 0 END),0) AS reporting,
            coalesce(sum(CASE WHEN coalesce(v.last_communication_at,t.received_at)>=:freshAfter AND coalesce(v.last_communication_at,t.received_at)<=:now THEN 1 ELSE 0 END),0) AS online,
            coalesce(sum(CASE WHEN coalesce(v.last_communication_at,t.received_at)>=:freshAfter AND coalesce(v.last_communication_at,t.received_at)<=:now AND (t.latitude IS NULL OR t.longitude IS NULL OR coalesce(t.satellites,-1)=0) THEN 1 ELSE 0 END),0) AS online_no_gps,
            coalesce(sum(CASE WHEN coalesce(v.last_communication_at,t.received_at)>=:freshAfter AND coalesce(v.last_communication_at,t.received_at)<=:now AND t.speed_kph>5 THEN 1 ELSE 0 END),0) AS moving,
            coalesce(sum(CASE WHEN coalesce(v.last_communication_at,t.received_at)>=:freshAfter AND coalesce(v.last_communication_at,t.received_at)<=:now AND coalesce(t.speed_kph,0)<=5 AND t.ignition=true THEN 1 ELSE 0 END),0) AS idle,
            coalesce(sum(CASE WHEN coalesce(v.last_communication_at,t.received_at)>=:freshAfter AND coalesce(v.last_communication_at,t.received_at)<=:now AND coalesce(t.speed_kph,0)<=5 AND coalesce(t.ignition,false)=false THEN 1 ELSE 0 END),0) AS stopped,
            avg(t.speed_kph) AS average_speed,avg(t.voltage_mv)/1000.0 AS average_voltage
          FROM vehicles v LEFT JOIN device_latest_state t ON t.device_id=v.id AND LICENCE_CONTROL
            AND (v.data_visible_from IS NULL OR t.event_time>=v.data_visible_from)
          """.replace("LICENCE_CONTROL",com.trackpro.licensing.ScopedLicenceSql.permits("v","control")),params);
        long total=n(totals,"total"),reporting=n(totals,"reporting"),online=n(totals,"online");
        var fleet=new Fleet(total,reporting,online,reporting-online,total-reporting,d(totals,"average_speed"),d(totals,"average_voltage"),
                new Motion(n(totals,"moving"),n(totals,"idle"),n(totals,"stopped"),total-online),n(totals,"online_no_gps"));
        Fuel fuel=null;
        if(permissions.permits("/api/v1/fuel","GET")){
            var f=jdbc.queryForMap(latest(base+"""
              , fuel_sources(vehicle_id,sensor_id,data_visible_from,tank_capacity_liters) AS (
                SELECT v.id AS vehicle_id,s.id AS sensor_id,s.data_visible_from,s.tank_capacity_liters
                FROM vehicles v JOIN scoped s ON s.gateway_device_id=v.id AND lower(s.device_type)='fuel sensor'
                  WHERE LICENCE_FUEL_SENSOR AND LICENCE_FUEL_VEHICLE
                UNION ALL
                SELECT v.id,v.id,v.data_visible_from,v.tank_capacity_liters FROM vehicles v
                WHERE LICENCE_FUEL_VEHICLE AND v.id NOT IN (SELECT s.gateway_device_id FROM scoped s WHERE lower(s.device_type)='fuel sensor' AND s.gateway_device_id IS NOT NULL)
              ), source_readings(vehicle_id,sensor_id,tank_capacity_liters,id,fuel_level_pct,fuel_liters) AS (
                SELECT s.vehicle_id,s.sensor_id,s.tank_capacity_liters,f.id,f.fuel_level_pct,f.fuel_liters
                FROM fuel_sources s LEFT JOIN fuel_readings f ON f.id=(SELECT r.id FROM fuel_readings r
                  WHERE r.device_id=s.sensor_id AND (s.data_visible_from IS NULL OR r.event_time>=s.data_visible_from)
                  ORDER BY r.event_time DESC,r.received_at DESC,r.id DESC FETCH FIRST 1 ROW ONLY)
              ), vehicle_fuel(vehicle_id,reported,expected,litres,percent) AS (
                SELECT vehicle_id,count(id) AS reported,count(*) AS expected,
                  CASE WHEN count(fuel_liters)=count(*) THEN sum(fuel_liters) ELSE NULL END AS litres,
                  CASE WHEN count(*)=1 THEN max(fuel_level_pct)
                    WHEN count(fuel_liters)=count(*) AND count(CASE WHEN tank_capacity_liters>0 THEN 1 END)=count(*)
                    THEN 100.0*sum(fuel_liters)/sum(tank_capacity_liters) ELSE NULL END AS percent
                FROM source_readings GROUP BY vehicle_id
              )
              SELECT coalesce(sum(CASE WHEN reported=expected THEN 1 ELSE 0 END),0) AS vehicles,
                avg(percent) AS average_percent,
                CASE WHEN count(CASE WHEN reported>0 AND litres IS NULL THEN 1 END)=0 THEN sum(litres) ELSE NULL END AS total_litres,
                coalesce(sum(CASE WHEN percent<15 THEN 1 ELSE 0 END),0) AS low_fuel FROM vehicle_fuel
              """.replace("LICENCE_FUEL_SENSOR",com.trackpro.licensing.ScopedLicenceSql.permits("s","fuel")).replace("LICENCE_FUEL_VEHICLE",com.trackpro.licensing.ScopedLicenceSql.permits("v","fuel")),"fuel_readings","f","r","r.id,r.fuel_level_pct,r.fuel_liters"),params);
            fuel=new Fuel(n(f,"vehicles"),d(f,"average_percent"),d(f,"total_litres"),n(f,"low_fuel"));
        }
        var driver=jdbc.queryForMap("""
          SELECT count(*) AS total,coalesce(sum(CASE WHEN u.total_trips_scored>0 THEN 1 ELSE 0 END),0) AS scored
          FROM users u WHERE u.enabled=true AND (:globalScope=true OR u.organisation_id IN (:accountIds) OR (:personalScope=true AND u.id=:actor))
            AND EXISTS(SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=u.id AND r.name='DRIVER')
          """,params);
        Long cameras=permissions.permits("/api/v1/dashcams","GET")?jdbc.queryForObject(SCOPED+"SELECT count(*) FROM scoped s WHERE lower(s.device_type)='dashcam' AND "+com.trackpro.licensing.ScopedLicenceSql.permits("s","video"),params,Long.class):null;
        String alertAccess=com.trackpro.licensing.ScopedLicenceSql.permits("s","control")+
            " AND (a.alert_type NOT IN ('LOW_FUEL','FUEL_DRAINAGE','FUEL_REFUEL') OR "+(permissions.permits("/api/v1/fuel","GET")?com.trackpro.licensing.ScopedLicenceSql.permits("s","fuel"):"false")+
            ") AND (a.alert_type<>'DASHCAM_ALERT' OR "+(permissions.permits("/api/v1/dashcams","GET")?com.trackpro.licensing.ScopedLicenceSql.permits("s","video"):"false")+")";
        long open=jdbc.queryForObject(SCOPED+"SELECT count(*) FROM device_alerts a JOIN scoped s ON s.id=a.device_id WHERE a.acknowledged=false AND "+alertAccess+" AND (s.data_visible_from IS NULL OR a.alert_time>=s.data_visible_from)",params,Long.class);
        var recent=jdbc.query(SCOPED+"""
          SELECT a.id,a.device_id,a.message,a.alert_type,a.alert_time,a.acknowledged FROM device_alerts a JOIN scoped s ON s.id=a.device_id WHERE LICENCE_ACTIVITY AND (s.data_visible_from IS NULL OR a.alert_time>=s.data_visible_from)
          ORDER BY a.alert_time DESC,a.id DESC FETCH FIRST 24 ROWS ONLY
          """.replace("LICENCE_ACTIVITY",alertAccess),params,(row,index)->new Activity(row.getObject("id",UUID.class),row.getObject("device_id",UUID.class),row.getString("message"),row.getString("alert_type"),row.getTimestamp("alert_time").toInstant(),row.getBoolean("acknowledged")));
        var result=new Snapshot(now,fleet,fuel,new Drivers(n(driver,"total"),n(driver,"scored")),cameras,open,recent);
        if(ttlMillis>0){
            long at=clock.millis();
            if(cache.size()>=CACHE_LIMIT){cache.values().removeIf(entry->entry.expiresAt()<=at);if(cache.size()>=CACHE_LIMIT)cache.clear();}
            cache.put(key,new Cached(result,at+ttlMillis));
        }
        return result;
    }
    private static long n(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static Double d(Map<String,Object> row,String key){return row.get(key)==null?null:((Number)row.get(key)).doubleValue();}
}
