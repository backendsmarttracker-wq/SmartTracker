package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.UnauthorizedException;
import com.trackpro.licensing.ScopedLicenceSql;
import com.trackpro.security.DeviceScope;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/** Fleet distance, trips and driving events per local day. Distance follows the same rules as {@link DashboardMileageService}. */
@Service
public class FleetTrendsService {
    public record Day(LocalDate date,double onTripKm,double offTripKm,long trips,long incidents){}
    public record Incident(String type,long count){}
    /** Kilometres are zero on a day without movement; {@code measured} is false when no vehicle reported any distance input. */
    public record Trends(Instant generatedAt,boolean measured,List<Day> days,List<Incident> incidents){}

    static final int MAX_DAYS=31;
    private static final int BUCKET_SECONDS=900; // Every time zone offset is a multiple of 15 minutes.
    private static final int CACHE_LIMIT=2_000;
    /** Measured on production: a week takes about 1 s, a month 4 to 20 s depending on what is already in memory. */
    private static final Duration CACHE_TTL=Duration.ofMinutes(2),LONG_CACHE_TTL=Duration.ofMinutes(15);
    private static final int QUERY_SECONDS=45;
    /** Heavy reads take turns, so a few people opening a month cannot occupy the connection pool. No connection is held while waiting. */
    private final java.util.concurrent.Semaphore turns=new java.util.concurrent.Semaphore(2,true);
    /** Behaviour on the road only; connectivity, ignition, zone and maintenance notices are not driving events. */
    private static final String DRIVING="'OVERSPEED','HARSH_BRAKE','HARSH_ACCEL','HARSH_CORNERING','IDLE_EXCEEDED','CRASH','IMPACT','SOS'";
    private static final String VIDEO="'VIDEO_FORWARD_COLLISION','VIDEO_LANE_DEPARTURE','VIDEO_TAILGATING','VIDEO_PEDESTRIAN_COLLISION','VIDEO_DRIVER_FATIGUE','VIDEO_DRIVER_DISTRACTION','VIDEO_PHONE_USE','VIDEO_SMOKING','VIDEO_SEATBELT'";

    private static final String SCOPED="WITH RECURSIVE scoped(id,organisation_id,owner_user_id,device_type,gateway_device_id,data_visible_from) AS (SELECT d.id,d.organisation_id,d.owner_user_id,d.device_type,d.gateway_device_id,d.data_visible_from FROM devices d WHERE "+DeviceScope.predicate()+") "+ScopedLicenceSql.CTES;
    private static final String VEHICLE="lower(coalesce(d.device_type,''))<>'fuel sensor' AND (lower(coalesce(d.device_type,''))<>'dashcam' OR d.gateway_device_id IS NULL) AND "+ScopedLicenceSql.permits("d","history");
    private static final String BUCKET="CAST(FLOOR(epoch/"+BUCKET_SECONDS+") AS BIGINT)";

    private record CacheKey(DeviceScope.Selection scope,WorkspaceAccessService.Snapshot permissions,int days,ZoneId zone){}
    private record Cached(Trends value,Instant expiresAt){}
    private final Map<CacheKey,Cached> cache=new ConcurrentHashMap<>();
    private final NamedParameterJdbcTemplate jdbc;private final DeviceScope scopes;private final WorkspaceAccessService access;private final Clock clock;
    @org.springframework.beans.factory.annotation.Autowired
    public FleetTrendsService(NamedParameterJdbcTemplate jdbc,DeviceScope scopes,WorkspaceAccessService access){this(jdbc,scopes,access,Clock.systemUTC());}
    FleetTrendsService(NamedParameterJdbcTemplate jdbc,DeviceScope scopes,WorkspaceAccessService access,Clock clock){var bounded=new org.springframework.jdbc.core.JdbcTemplate(jdbc.getJdbcTemplate().getDataSource());bounded.setQueryTimeout(QUERY_SECONDS);this.jdbc=new NamedParameterJdbcTemplate(bounded);this.scopes=scopes;this.access=access;this.clock=clock;}

    /** The last {@code days} local days, today included. */
    public Trends trends(int days,String timeZone,List<UUID> accounts){
        if(days<1||days>MAX_DAYS)throw new BadRequestException("Choose between 1 and "+MAX_DAYS+" days");
        ZoneId zone;
        try{zone=ZoneId.of(timeZone);}catch(DateTimeException|NullPointerException invalid){throw new BadRequestException("Unknown time zone");}
        var scope=scopes.resolve(accounts);
        var permissions=access.snapshot(scope.actor()).orElseThrow(()->new UnauthorizedException("Account unavailable"));
        if(!permissions.permits("/api/v1/dashboard/trends","GET"))throw new org.springframework.security.access.AccessDeniedException("Dashboard unavailable");
        Instant now=clock.instant();
        var key=new CacheKey(scope,permissions,days,zone);
        var hit=cache.get(key);
        if(hit!=null&&hit.expiresAt().isAfter(now))return hit.value();
        try{if(!turns.tryAcquire(QUERY_SECONDS,java.util.concurrent.TimeUnit.SECONDS))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Trends are busy. Try again shortly.");}
        catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Trends are unavailable.");}
        try{
            hit=cache.get(key); // Someone else may have computed the same view during the wait.
            if(hit!=null&&hit.expiresAt().isAfter(now))return hit.value();
            var value=compute(days,zone,scope,permissions,now);
            if(cache.size()>=CACHE_LIMIT)cache.values().removeIf(entry->!entry.expiresAt().isAfter(now));
            if(cache.size()<CACHE_LIMIT)cache.put(key,new Cached(value,now.plus(days>7?LONG_CACHE_TTL:CACHE_TTL)));
            return value;
        }finally{turns.release();}
    }

    private Trends compute(int days,ZoneId zone,DeviceScope.Selection scope,WorkspaceAccessService.Snapshot permissions,Instant now){
        LocalDate today=LocalDate.ofInstant(now,zone),first=today.minusDays(days-1L);
        Instant from=first.atStartOfDay(zone).toInstant();
        var params=scope.parameters().addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(now)).addValue("licenceNow",Timestamp.from(now))
                .addValue("nowEpoch",now.getEpochSecond());
        var onTrip=new TreeMap<LocalDate,Double>();var offTrip=new TreeMap<LocalDate,Double>();
        var trips=new TreeMap<LocalDate,Long>();var incidentDays=new TreeMap<LocalDate,Long>();var incidentTypes=new TreeMap<String,Long>();

        boolean[] measured={false};
        jdbc.query(SCOPED+DISTANCE,params,row->{
            var day=day(row.getLong("bucket"),zone);measured[0]=true;
            onTrip.merge(day,row.getDouble("on_trip_m")/1000,Double::sum);offTrip.merge(day,row.getDouble("off_trip_m")/1000,Double::sum);
        });
        jdbc.query(SCOPED+"SELECT "+BUCKET+" AS bucket,count(*) AS total FROM (SELECT EXTRACT(EPOCH FROM t.started_at) AS epoch FROM trips t JOIN scoped d ON d.id=t.device_id WHERE "+VEHICLE+" AND t.started_at>=:from AND t.started_at<:to AND (d.data_visible_from IS NULL OR t.started_at>=d.data_visible_from)) starts GROUP BY "+BUCKET,params,
                row->{trips.merge(day(row.getLong("bucket"),zone),row.getLong("total"),Long::sum);});
        boolean video=permissions.permits("/api/v1/dashcams","GET");
        jdbc.query(SCOPED+"SELECT "+BUCKET+" AS bucket,alert_type,count(*) AS total FROM (SELECT EXTRACT(EPOCH FROM a.alert_time) AS epoch,a.alert_type FROM device_alerts a JOIN scoped d ON d.id=a.device_id WHERE a.alert_time>=:from AND a.alert_time<:to AND (d.data_visible_from IS NULL OR a.alert_time>=d.data_visible_from) AND ((a.alert_type IN ("+DRIVING+") AND "+ScopedLicenceSql.permits("d","control")+")"
                +(video?" OR (a.alert_type IN ("+VIDEO+") AND "+ScopedLicenceSql.permits("d","video")+")":"")+")) events GROUP BY "+BUCKET+",alert_type",params,row->{
            incidentDays.merge(day(row.getLong("bucket"),zone),row.getLong("total"),Long::sum);incidentTypes.merge(row.getString("alert_type"),row.getLong("total"),Long::sum);
        });

        var result=new ArrayList<Day>(days);
        for(var day=first;!day.isAfter(today);day=day.plusDays(1))
            result.add(new Day(day,round(onTrip.getOrDefault(day,0d)),round(offTrip.getOrDefault(day,0d)),trips.getOrDefault(day,0L),incidentDays.getOrDefault(day,0L)));
        var incidents=incidentTypes.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).map(entry->new Incident(entry.getKey(),entry.getValue())).toList();
        return new Trends(now,measured[0],List.copyOf(result),incidents);
    }

    /**
     * Metres between consecutive reports, from the odometer when the tracker sends one and otherwise between valid fixes.
     * A stretch belongs to a trip when it ends inside that trip. Trips and stretches are merged in one ordered pass, because
     * joining every stretch to every trip of its vehicle grows with both.
     */
    private static final String DISTANCE="""
        , events(device_id,odometer_m,latitude,longitude,speed,gps_fix,event_time,received_at,id,epoch) AS (
          SELECT e.device_id,e.odometer_m,e.latitude,e.longitude,COALESCE(e.speed_kph,0),e.gps_fix,e.event_time,e.received_at,e.id,EXTRACT(EPOCH FROM e.event_time)
          FROM telemetry_events e JOIN scoped d ON d.id=e.device_id WHERE VEHICLE AND e.event_time>=:from AND e.event_time<:to AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from)
        ), odometer(device_id,odometer_m,previous_m,epoch) AS (
          SELECT device_id,odometer_m,LAG(odometer_m) OVER(PARTITION BY device_id ORDER BY event_time,received_at,id),epoch FROM events WHERE odometer_m IS NOT NULL AND odometer_m>=0
        ), metered(device_id) AS (
          SELECT device_id FROM odometer GROUP BY device_id HAVING count(*)>=2
        ), fixes(device_id,latitude,longitude,speed,epoch,previous_lat,previous_lng,previous_speed,previous_epoch) AS (
          SELECT device_id,latitude,longitude,speed,epoch,LAG(latitude) OVER w,LAG(longitude) OVER w,LAG(speed) OVER w,LAG(epoch) OVER w
          FROM events WHERE device_id NOT IN (SELECT device_id FROM metered) AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
            AND NOT (latitude=0 AND longitude=0) AND (gps_fix IS NULL OR gps_fix=true)
          WINDOW w AS (PARTITION BY device_id ORDER BY event_time,received_at,id)
        ), hops(device_id,epoch,speed,previous_speed,seconds,metres) AS (
          SELECT device_id,epoch,speed,previous_speed,epoch-previous_epoch,
            2*6371000*ASIN(SQRT(LEAST(1,POWER(SIN(RADIANS(latitude-previous_lat)/2),2)
              +COS(RADIANS(previous_lat))*COS(RADIANS(latitude))*POWER(SIN(RADIANS(longitude-previous_lng)/2),2))))
          FROM fixes WHERE previous_lat IS NOT NULL
        ), marks(device_id,epoch,kind,trip_until,metres) AS (
          SELECT o.device_id,o.epoch,1,CAST(NULL AS DOUBLE PRECISION),CAST(CASE WHEN o.odometer_m>=o.previous_m THEN o.odometer_m-o.previous_m ELSE 0 END AS DOUBLE PRECISION)
          FROM odometer o JOIN metered m ON m.device_id=o.device_id WHERE o.previous_m IS NOT NULL
          UNION ALL
          SELECT device_id,epoch,1,CAST(NULL AS DOUBLE PRECISION),CAST(CASE WHEN seconds<=0 OR metres>70*seconds THEN 0 WHEN speed>3 OR previous_speed>3 OR metres>=150 THEN metres ELSE 0 END AS DOUBLE PRECISION) FROM hops
          UNION ALL
          SELECT t.device_id,EXTRACT(EPOCH FROM t.started_at),0,CAST(COALESCE(EXTRACT(EPOCH FROM t.ended_at),:nowEpoch) AS DOUBLE PRECISION),CAST(0 AS DOUBLE PRECISION)
          FROM trips t JOIN scoped d ON d.id=t.device_id WHERE VEHICLE AND t.started_at<:to AND (t.ended_at IS NULL OR t.ended_at>=:from) AND (d.data_visible_from IS NULL OR t.started_at>=d.data_visible_from)
        ), placed(epoch,kind,metres,trip_until) AS (
          SELECT epoch,kind,metres,MAX(trip_until) OVER(PARTITION BY device_id ORDER BY epoch,kind DESC ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) FROM marks
        )
        SELECT BUCKET AS bucket,SUM(CASE WHEN trip_until>=epoch THEN metres ELSE 0 END) AS on_trip_m,SUM(CASE WHEN trip_until>=epoch THEN 0 ELSE metres END) AS off_trip_m
        FROM placed WHERE kind=1 GROUP BY BUCKET
        """.replace("VEHICLE",VEHICLE).replace("BUCKET",BUCKET);

    private static LocalDate day(long bucket,ZoneId zone){return LocalDate.ofInstant(Instant.ofEpochSecond(bucket*BUCKET_SECONDS),zone);}
    private static double round(double km){return Math.round(km*100)/100d;}
}
