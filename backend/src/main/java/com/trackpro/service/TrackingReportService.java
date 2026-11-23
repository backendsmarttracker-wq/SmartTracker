package com.trackpro.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.geofence.GeofenceGeometry;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.trackpro.service.FuelReportService.*;

@Service @Transactional(readOnly=true)
public class TrackingReportService {
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.geocode.ReportLocationService locations;
    public static final List<String> KINDS=List.of("mileage","activity","driver-activity","status","trips","distance-speed","stops-idle","parking","engine-hours","device-connectivity","vehicle-connectivity","online-vehicles","offline-vehicles","inactive-vehicles","online-devices","offline-devices","inactive-devices","device-overview","connectivity","geofence-activity","poi-visits","trips-between-geofences","alerts","violations","speeding","unit-exception","device-minute","sensor-timeline","driver-behavior-summary","driver-scoreboard","driver-event-log","driver-risk-report","elock-status","elock-events","elock-commands","group-summary","group-comparison","group-daily-distance","group-exceptions-by-group","group-connectivity");
    private final FleetReadScope scope;private final FleetTripService trips;private final DashboardMileageService mileage;
    private final NamedParameterJdbcTemplate jdbc;private final TelemetryEventRepository telemetry;private final GeofenceRepository zones;private final PlaceRepository places;private final FleetRecordRepository records;private final ObjectMapper mapper;private final com.trackpro.scorecard.calculator.ScoreBandResolver bands;
    public TrackingReportService(FleetReadScope scope,FleetTripService trips,DashboardMileageService mileage,NamedParameterJdbcTemplate jdbc,TelemetryEventRepository telemetry,GeofenceRepository zones,PlaceRepository places,FleetRecordRepository records,ObjectMapper mapper,com.trackpro.scorecard.calculator.ScoreBandResolver bands){this.scope=scope;this.trips=trips;this.mileage=mileage;this.jdbc=jdbc;this.telemetry=telemetry;this.zones=zones;this.places=places;this.records=records;this.mapper=mapper;this.bands=bands;}
    private static Column c(String key,String label){return new Column(key,label,false);}private static Column n(String key,String label){return new Column(key,label,true);}
    public static Definition definition(String kind){
        if(!KINDS.contains(kind))throw new NotFoundException("Report not found");
        String title=switch(kind){case "mileage"->"Mileage Report";case "activity"->"Daily Activity Report";case "driver-activity"->"Driver Activity Report";case "status"->"Status / Last Position";case "trips"->"Trip Report";case "distance-speed"->"Daily Distance & Speed";case "stops-idle"->"Stops and Idle";case "parking"->"Parking Report";case "engine-hours"->"Engine Hours";case "device-connectivity"->"Device Online / Offline / Inactive";case "vehicle-connectivity"->"Vehicle Online / Offline / Inactive";case "connectivity"->"Connectivity History (GPS Gaps)";case "geofence-activity"->"Geofence Activity";case "poi-visits"->"POI Visits";case "trips-between-geofences"->"Trips Between Geofences";case "alerts"->"Alerts Report";case "violations"->"Violations Report";case "speeding"->"Speeding Report";case "unit-exception"->"Unit Exception Report";case "device-minute"->"Device Status by Minute";case "group-daily-distance"->"Group Daily Distance Travelled";case "group-exceptions-by-group"->"Exceptions by Group";case "elock-events"->"E-Lock Event Log";case "elock-commands"->"E-Lock Command Audit";case "elock-status"->"E-Lock Status";default->Arrays.stream(kind.split("-")).map(word->Character.toUpperCase(word.charAt(0))+word.substring(1)).collect(java.util.stream.Collectors.joining(" "));};
        List<Column> columns;
        if(current(kind))columns=List.of(c("vehiclePlate","Vehicle / device"),c("imei","IMEI"),c("status","Connectivity"),c("time","Last report"),n("latitude","Latitude"),n("longitude","Longitude"),n("speedKph","Speed (km/h)"),c("simNumber","SIM"),c("carrier","Carrier"));
        else if(kind.equals("mileage"))columns=List.of(c("vehiclePlate","Vehicle"),n("distanceKm","Distance (km)"),n("tripCount","Trips"),n("samples","Distance samples"));
        else if(Set.of("activity","distance-speed").contains(kind))columns=List.of(c("vehiclePlate","Vehicle"),c("day","Day (UTC)"),n("tripCount","Trips"),n("distanceKm","Distance (km)"),n("durationSeconds","Trip duration (s)"),n("averageSpeedKph","Average speed (km/h)"),n("maxSpeedKph","Maximum speed (km/h)"));
        else if(kind.equals("driver-activity"))columns=List.of(c("driver","Driver"),n("tripCount","Trips"),n("distanceKm","Distance (km)"),n("durationSeconds","Driving time (s)"));
        else if(kind.equals("trips")||kind.equals("trips-between-geofences"))columns=List.of(c("vehiclePlate","Vehicle"),c("driver","Driver"),c("time","Started"),c("endedAt","Ended"),c("startZone","Start zone"),c("endZone","End zone"),n("distanceKm","Distance (km)"),n("durationSeconds","Duration (s)"),c("status","Status"));
        else if(Set.of("stops-idle","parking").contains(kind))columns=List.of(c("vehiclePlate","Vehicle"),c("time","Started"),c("endedAt","Ended"),c("status","Session"),n("durationSeconds","Duration (s)"),n("latitude","Latitude"),n("longitude","Longitude"));
        else if(kind.equals("engine-hours"))columns=List.of(c("vehiclePlate","Vehicle"),n("engineHours","Observed engine hours"),n("observedSeconds","Observed (s)"),n("unknownSeconds","Unknown intervals (s)"));
        else if(kind.equals("connectivity"))columns=List.of(c("vehiclePlate","Vehicle"),n("onlineSeconds","Reporting (s)"),n("offlineSeconds","GPS gaps (s)"),n("uptimePercent","Reporting (%)"),c("time","Last report in range"));
        else if(Set.of("geofence-activity","poi-visits").contains(kind))columns=List.of(c("vehiclePlate","Vehicle"),c("place","Place"),c("time","Entered / first observed"),c("endedAt","Exited / last observed"),n("durationSeconds","Observed dwell (s)"),c("status","Visit"));
        else if(kind.startsWith("driver-")&&!kind.equals("driver-event-log"))columns=List.of(c("driver","Driver"),n("score","Average score"),n("tripCount","Scored trips"),c("status","Risk band"));
        else if(kind.startsWith("group-"))columns=List.of(c("group","Group"),c("vehiclePlate","Vehicle"),c("day","Day (UTC)"),n("distanceKm","Distance (km)"),n("tripCount","Trips"),n("eventCount","Exceptions"),n("uptimePercent","Reporting (%)"));
        else if(kind.equals("elock-status"))columns=List.of(c("vehiclePlate","Vehicle"),c("lockSerial","Lock serial"),c("status","Seal state"),c("time","Last event"));
        else if(kind.equals("elock-commands"))columns=List.of(c("vehiclePlate","Vehicle"),c("time","Sent"),c("label","Command"),c("status","Delivery status"),c("repliedAt","Replied"));
        else if(Set.of("device-minute","sensor-timeline").contains(kind))columns=List.of(c("vehiclePlate","Vehicle"),c("time","Time"),n("speedKph","Speed (km/h)"),c("ignition","Ignition"),n("voltageV","Voltage (V)"),n("latitude","Latitude"),n("longitude","Longitude"),c("status","GPS fix"));
        else columns=List.of(c("vehiclePlate","Vehicle"),c("time","Time"),c("alertType","Event"),c("status","Severity"),c("message","Message"),n("speedKph","Speed (km/h)"),n("latitude","Latitude"),n("longitude","Longitude"));
        if(columns.stream().anyMatch(column->column.key().equals("latitude"))){
            var withLocation=new ArrayList<Column>();
            for(var column:columns){if(column.key().equals("latitude"))withLocation.add(c("location","Location (© OpenStreetMap contributors)"));else if(!column.key().equals("longitude"))withLocation.add(column);}
            columns=withLocation;
        }
        return new Definition(kind,title,current(kind)?"Current state. Device connectivity counts communication reports, including heartbeats; missing positions stay unavailable.":"Recorded data in the selected period. Missing measurements stay unavailable; unobserved GPS intervals are not counted as driving or dwell. Synchronous runs support up to 1,000 devices and 50,000 samples.",columns);
    }
    private static boolean current(String kind){return Set.of("status","device-connectivity","vehicle-connectivity","online-vehicles","offline-vehicles","inactive-vehicles","online-devices","offline-devices","inactive-devices","device-overview").contains(kind);}
    public List<Map<String,Object>> rows(String kind,Instant from,Instant to,List<UUID> accounts){return rows(kind,from,to,accounts,java.time.ZoneOffset.UTC);}
    /** Daily rows (distance & speed, activity, trips by day) are grouped by calendar days in {@code zone}. */
    public List<Map<String,Object>> rows(String kind,Instant from,Instant to,List<UUID> accounts,java.time.ZoneId zone){
        return locations.enrich(loadRows(kind,from,to,accounts,zone));
    }
    private List<Map<String,Object>> loadRows(String kind,Instant from,Instant to,List<UUID> accounts,java.time.ZoneId zone){
        definition(kind);validatePeriod(from,to);
        if(kind.equals("mileage")){var rows=new ArrayList<Map<String,Object>>();int page=0;org.springframework.data.domain.Page<com.trackpro.controller.DashboardMileageController.MileageRow> result;do{result=mileage.list(from,to,accounts,page++,100,"");for(var item:result){var row=new LinkedHashMap<String,Object>();row.put("id",item.deviceId());row.put("deviceId",item.deviceId());row.put("vehiclePlate",item.vehiclePlate()==null?item.name():item.vehiclePlate());row.put("distanceKm",item.distanceKm());row.put("tripCount",item.tripCount());row.put("samples",item.samples());rows.add(row);}}while(result.hasNext());return rows;}
        if(Set.of("trips","activity","distance-speed","driver-activity","trips-between-geofences").contains(kind))return tripRows(kind,from,to,accounts,zone);
        boolean allDevices=kind.contains("device")||kind.equals("sensor-timeline")||kind.startsWith("elock");
        var fleet=scope.devices(accounts,current(kind)?"control":kind.startsWith("driver-")?"video":"history",allDevices?"all":"vehicles");
        if(fleet.isEmpty())return List.of();var ids=fleet.stream().map(DeviceEntity::getId).toList();var byId=new HashMap<UUID,DeviceEntity>();fleet.forEach(device->byId.put(device.getId(),device));
        var params=new MapSqlParameterSource("ids",ids).addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(to));
        if(current(kind))return currentRows(kind,fleet);
        if(kind.startsWith("group-"))return groups(kind,from,to,accounts,fleet);
        if(kind.equals("elock-status"))return sql("SELECT l.id,l.device_id,l.lock_serial,l.status,l.last_event_at AS time FROM elock_devices l JOIN devices d ON d.id=l.device_id WHERE l.device_id IN (:ids) AND l.organisation_id=d.organisation_id",params,byId);
        if(kind.equals("elock-commands"))return sql("SELECT c.id,c.device_id,c.created_at AS time,c.label,c.status,c.replied_at FROM device_commands c JOIN devices d ON d.id=c.device_id WHERE c.device_id IN (:ids) AND c.created_at>=:from AND c.created_at<:to AND (d.data_visible_from IS NULL OR c.created_at>=d.data_visible_from) AND EXISTS(SELECT 1 FROM elock_devices l WHERE l.device_id=d.id AND l.organisation_id=d.organisation_id) ORDER BY c.created_at DESC LIMIT 10001",params,byId);
        if(kind.startsWith("driver-")&&!kind.equals("driver-event-log")){
            var rows=sql("SELECT u.id,t.device_id,u.display_name AS driver,avg(coalesce(s.adjusted_score,s.score)) AS score,count(*) AS trip_count FROM driver_scores s JOIN trips t ON t.id=s.trip_id JOIN users u ON u.id=s.driver_id JOIN devices d ON d.id=t.device_id WHERE t.device_id IN (:ids) AND u.organisation_id=d.organisation_id AND s.org_id=d.organisation_id AND t.started_at>=:from AND t.started_at<:to AND (d.data_visible_from IS NULL OR t.started_at>=d.data_visible_from) GROUP BY u.id,u.display_name,t.device_id ORDER BY score DESC LIMIT 10001",params,byId);
            var drivers=new LinkedHashMap<Object,Map<String,Object>>();
            for(var row:rows){var total=drivers.computeIfAbsent(row.get("id"),id->{var value=new LinkedHashMap<String,Object>();value.put("id",id);value.put("driver",row.get("driver"));value.put("weightedScore",0d);value.put("tripCount",0L);return value;});long count=((Number)row.get("tripCount")).longValue();total.put("weightedScore",((Number)total.get("weightedScore")).doubleValue()+((Number)row.get("score")).doubleValue()*count);total.put("tripCount",((Number)total.get("tripCount")).longValue()+count);}
            rows=new ArrayList<>(drivers.values());rows.forEach(row->{double score=((Number)row.remove("weightedScore")).doubleValue()/((Number)row.get("tripCount")).longValue();row.put("score",score);row.put("status",bands.resolve((int)score).name());});rows.sort(Comparator.comparingDouble(row->-((Number)row.get("score")).doubleValue()));return kind.equals("driver-risk-report")?rows.stream().filter(row->Set.of("POOR","CRITICAL").contains(row.get("status"))).toList():rows;
        }
        if(Set.of("alerts","violations","speeding","unit-exception","driver-event-log","elock-events").contains(kind)){
            String extra=kind.equals("speeding")?" AND a.alert_type='OVERSPEED'":Set.of("driver-event-log","unit-exception").contains(kind)?" AND a.alert_type IN ('OVERSPEED','HARSH_ACCEL','HARSH_BRAKE','HARSH_CORNERING','IDLE_EXCEEDED','POWER_CUT')":kind.equals("elock-events")?" AND EXISTS(SELECT 1 FROM elock_devices l WHERE l.device_id=d.id AND l.organisation_id=d.organisation_id)":"";
            return sql("SELECT a.id,a.device_id,a.alert_time AS time,a.alert_type,a.severity AS status,a.message,a.speed_kph,a.latitude,a.longitude FROM device_alerts a JOIN devices d ON d.id=a.device_id WHERE a.device_id IN (:ids) AND a.alert_time>=:from AND a.alert_time<:to AND (d.data_visible_from IS NULL OR a.alert_time>=d.data_visible_from)"+extra+" ORDER BY a.alert_time DESC LIMIT 10001",params,byId);
        }
        var samples=Set.of("device-minute","sensor-timeline").contains(kind)?samples(ids,from,to):stateSamples(ids,from,to);
        if(kind.equals("device-minute")||kind.equals("sensor-timeline")){var rows=new ArrayList<Map<String,Object>>();var seen=new HashSet<String>();for(var sample:samples){String key=sample.device()+":"+sample.time().getEpochSecond()/60;if(kind.equals("device-minute")&&!seen.add(key))continue;var row=base(byId.get(sample.device()));row.put("id",sample.id());row.put("time",sample.time());row.put("speedKph",sample.speed());row.put("ignition",sample.ignition());row.put("voltageV",sample.voltage()==null?null:sample.voltage()/1000d);row.put("latitude",sample.lat());row.put("longitude",sample.lng());row.put("status",Boolean.FALSE.equals(sample.fix())?"INVALID_FIX":"RECORDED");rows.add(row);}return rows;}
        if(kind.equals("geofence-activity")||kind.equals("poi-visits"))return visits(kind,samples,byId);
        return intervals(kind,samples,fleet,from,to);
    }
    private List<Map<String,Object>> currentRows(String kind,List<DeviceEntity> fleet){
        var latest=new HashMap<UUID,TelemetryEvent>();telemetry.findLatestReportsForDevices(fleet.stream().map(DeviceEntity::getId).toList()).forEach(event->latest.put(event.getDevice().getId(),event));var rows=new ArrayList<Map<String,Object>>();var now=Instant.now();
        var positions=new HashMap<UUID,TelemetryEvent>();
        telemetry.findLatestForDevices(fleet.stream().map(DeviceEntity::getId).toList()).forEach(event->positions.put(event.getDevice().getId(),event));
        for(var device:fleet){var event=latest.get(device.getId());String status=event==null?"INACTIVE":event.getReceivedAt().isBefore(now.minusSeconds(900))?"OFFLINE":"ONLINE";if(kind.startsWith("online-")&&!status.equals("ONLINE")||kind.startsWith("offline-")&&!status.equals("OFFLINE")||kind.startsWith("inactive-")&&!status.equals("INACTIVE"))continue;
            var position=positions.get(device.getId());
            var row=base(device);row.put("status",status);row.put("time",event==null?null:event.getReceivedAt());row.put("latitude",position==null?null:position.getLatitude());row.put("longitude",position==null?null:position.getLongitude());row.put("positionTime",position==null?null:position.getEventTime());row.put("speedKph",event==null?null:event.getSpeedKph());row.put("simNumber",device.getSimNumber());row.put("carrier",device.getMobileCarrier());rows.add(row);
        }return rows;
    }
    private List<Map<String,Object>> tripRows(String kind,Instant from,Instant to,List<UUID> accounts,java.time.ZoneId zone){
        var source=trips.rows(new FleetTripService.Filter(from,to,accounts,null,"","",0,0,"trips",zone.getId()));var rows=new ArrayList<Map<String,Object>>();
        var fleet=scope.devices(accounts,"history","vehicles");var byId=new HashMap<UUID,DeviceEntity>();fleet.forEach(device->byId.put(device.getId(),device));
        var driverIds=new HashMap<String,UUID>();
        if(kind.equals("driver-activity")&&!source.isEmpty())jdbc.query("SELECT t.id,t.driver_id FROM trips t JOIN users u ON u.id=t.driver_id JOIN devices d ON d.id=t.device_id WHERE t.id IN (:tripIds) AND u.organisation_id=d.organisation_id",new MapSqlParameterSource("tripIds",source.stream().map(trip->UUID.fromString(trip.id())).toList()),(org.springframework.jdbc.core.RowCallbackHandler)r->driverIds.put(r.getObject("id").toString(),r.getObject("driver_id",UUID.class)));
        var positionsByDevice=kind.equals("trips-between-geofences")?tripPositions(source,to):Map.<UUID,List<Sample>>of();var zonesByAccount=new HashMap<UUID,List<GeofenceEntity>>();
        for(var trip:source){var row=new LinkedHashMap<String,Object>();row.put("id",trip.id());row.put("deviceId",trip.deviceId());row.put("vehiclePlate",trip.vehiclePlate()==null?trip.deviceName():trip.vehiclePlate());row.put("driver",trip.driverName());row.put("time",trip.startedAt());row.put("endedAt",trip.endedAt());row.put("day",trip.day());row.put("status",trip.status());row.put("distanceKm",trip.distanceKm());row.put("durationSeconds",trip.durationSeconds());row.put("tripCount",trip.tripCount());
            if(kind.equals("driver-activity"))row.put("driverId",driverIds.get(trip.id()));
            if(kind.equals("trips-between-geofences")){Instant end=trip.endedAt()==null||trip.endedAt().isAfter(to)?to:trip.endedAt();var positions=slice(positionsByDevice.getOrDefault(trip.deviceId(),List.of()),trip.startedAt(),end);if(positions.isEmpty())continue;var device=byId.get(trip.deviceId());if(device==null||device.getOrganisation()==null)continue;var orgZones=zonesByAccount.computeIfAbsent(device.getOrganisation().getId(),zones::findByOrganisationIdAndActiveTrue);var first=zoneAt(orgZones,positions.get(0));var last=zoneAt(orgZones,positions.get(positions.size()-1));if(first==null||last==null||first.getId().equals(last.getId()))continue;row.put("startZone",first.getName());row.put("endZone",last.getName());}
            rows.add(row);
        }
        if(Set.of("activity","distance-speed").contains(kind)&&!fleet.isEmpty()){
            var stats=new HashMap<String,Map<String,Object>>();
            var p=new MapSqlParameterSource("ids",byId.keySet()).addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(to)).addValue("offset",zone.getRules().getOffset(to).getTotalSeconds());
            jdbc.query("SELECT device_id,report_day,avg(speed_kph) AS average_speed,max(speed_kph) AS max_speed FROM (SELECT e.device_id,e.speed_kph,FLOOR((EXTRACT(EPOCH FROM e.event_time)+:offset)/86400) AS report_day FROM telemetry_events e JOIN devices d ON d.id=e.device_id WHERE e.device_id IN (:ids) AND e.event_time>=:from AND e.event_time<:to AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from) AND (e.gps_fix IS NULL OR e.gps_fix=true)) daily GROUP BY device_id,report_day",p,(org.springframework.jdbc.core.RowCallbackHandler)r->{var value=new LinkedHashMap<String,Object>();value.put("averageSpeedKph",r.getObject("average_speed"));value.put("maxSpeedKph",r.getObject("max_speed"));stats.put(r.getObject("device_id")+":"+java.time.LocalDate.ofEpochDay(r.getLong("report_day")),value);});
            var daily=new LinkedHashMap<String,Map<String,Object>>();
            for(var row:rows){String key=row.get("deviceId")+":"+row.get("day");var total=daily.get(key);if(total==null){total=new LinkedHashMap<>(row);total.put("id",key);daily.put(key,total);}else{sum(total,row,"tripCount");sum(total,row,"distanceKm");sum(total,row,"durationSeconds");}}
            rows=new ArrayList<>(daily.values());
            rows.forEach(row->{var value=stats.get(row.get("deviceId")+":"+row.get("day"));if(value!=null)row.putAll(value);});
        }
        if(!kind.equals("driver-activity"))return rows;
        // Keep unknown drivers separate by vehicle; never attribute their movement to a named driver.
        var groups=new LinkedHashMap<String,Map<String,Object>>();for(var row:rows){String key=row.get("driverId")==null?"unassigned:"+row.get("deviceId"):row.get("driverId").toString();var total=groups.computeIfAbsent(key,k->{var value=new LinkedHashMap<String,Object>();value.put("id",k);value.put("driver",row.get("driver")==null?"Unassigned":row.get("driver"));value.put("deviceId",row.get("deviceId"));value.put("tripCount",0L);value.put("distanceKm",0d);value.put("durationSeconds",0L);return value;});sum(total,row,"tripCount");sum(total,row,"durationSeconds");sum(total,row,"distanceKm");}return new ArrayList<>(groups.values());
    }
    record Sample(UUID id,UUID device,Instant time,Instant received,Double lat,Double lng,Double speed,Boolean ignition,Integer voltage,Boolean fix) {}
    /**
     * Fixed positions for every trip's device, loaded with one state-sample query per device covering all of that
     * device's trips (instead of one query per trip). Each list is in time order and is sliced per trip in memory.
     */
    private Map<UUID,List<Sample>> tripPositions(List<FleetTripService.Row> source,Instant to){
        var windows=new LinkedHashMap<UUID,Instant[]>();
        for(var trip:source){if(trip.deviceId()==null||trip.startedAt()==null)continue;Instant end=trip.endedAt()==null||trip.endedAt().isAfter(to)?to:trip.endedAt();
            windows.merge(trip.deviceId(),new Instant[]{trip.startedAt(),end},(a,b)->new Instant[]{a[0].isBefore(b[0])?a[0]:b[0],a[1].isAfter(b[1])?a[1]:b[1]});}
        var result=new HashMap<UUID,List<Sample>>();
        windows.forEach((device,window)->{if(!window[0].isBefore(window[1]))return;result.put(device,stateSamples(List.of(device),window[0],window[1]).stream().filter(point->point.lat()!=null&&point.lng()!=null&&!Boolean.FALSE.equals(point.fix())).toList());});
        return result;
    }
    /** The samples of a time-ordered list whose time is in [from, to), found by binary search. */
    static List<Sample> slice(List<Sample> ordered,Instant from,Instant to){
        int start=firstAtOrAfter(ordered,from),end=firstAtOrAfter(ordered,to);
        return start>=end?List.of():ordered.subList(start,end);
    }
    private static int firstAtOrAfter(List<Sample> ordered,Instant time){
        int low=0,high=ordered.size();
        while(low<high){int mid=(low+high)>>>1;if(ordered.get(mid).time().isBefore(time))low=mid+1;else high=mid;}
        return low;
    }
    private List<Sample> samples(List<UUID> ids,Instant from,Instant to){return FleetReadScope.bounded(jdbc.query("SELECT e.* FROM telemetry_events e JOIN devices d ON d.id=e.device_id WHERE e.device_id IN (:ids) AND e.event_time>=:from AND e.event_time<:to AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from) ORDER BY e.device_id,e.event_time,e.received_at,e.id LIMIT 50001",new MapSqlParameterSource("ids",ids).addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(to)),(r,i)->new Sample(r.getObject("id",UUID.class),r.getObject("device_id",UUID.class),r.getTimestamp("event_time").toInstant(),r.getTimestamp("received_at").toInstant(),(Double)r.getObject("latitude"),(Double)r.getObject("longitude"),(Double)r.getObject("speed_kph"),(Boolean)r.getObject("ignition"),(Integer)r.getObject("voltage_mv"),(Boolean)r.getObject("gps_fix"))),50000);}
    /**
     * The telemetry a state report needs, reduced in the database: every change of ignition, moving/stopped or GPS fix,
     * both edges of every reporting gap over a minute, and one sample per 30 s while moving / per 5 min while stopped.
     * Each kept sample stands for the identical-state samples after it, so stop, idle, engine-hour, connectivity and
     * zone-visit results match the raw series while a week of 5-second reporting shrinks from ~120,000 rows per vehicle
     * to a few thousand.
     */
    private List<Sample> stateSamples(List<UUID> ids,Instant from,Instant to){
        String sql="""
            WITH raw AS (
              SELECT e.id,e.device_id,e.event_time,e.received_at,e.latitude,e.longitude,e.speed_kph,e.ignition,e.voltage_mv,e.gps_fix,
                CASE WHEN e.speed_kph>5 THEN 1 ELSE 0 END AS moving,
                EXTRACT(EPOCH FROM e.event_time) AS epoch
              FROM telemetry_events e JOIN devices d ON d.id=e.device_id
              WHERE e.device_id IN (:ids) AND e.event_time>=:from AND e.event_time<:to
                AND (d.data_visible_from IS NULL OR e.event_time>=d.data_visible_from)
            ), marked AS (
              SELECT raw.*,
                LAG(ignition) OVER w AS previous_ignition,
                LAG(moving) OVER w AS previous_moving,
                LAG(gps_fix) OVER w AS previous_fix,
                LAG(epoch) OVER w AS previous_epoch,
                LEAD(epoch) OVER w AS next_epoch,
                ROW_NUMBER() OVER (PARTITION BY device_id,moving,FLOOR(epoch/CASE WHEN moving=1 THEN 30 ELSE 300 END)
                  ORDER BY event_time,received_at,id) AS bucket_rank
              FROM raw
              WINDOW w AS (PARTITION BY device_id ORDER BY event_time,received_at,id)
            )
            SELECT * FROM marked
            WHERE previous_epoch IS NULL OR next_epoch IS NULL OR bucket_rank=1
              OR previous_ignition IS DISTINCT FROM ignition OR previous_moving<>moving OR previous_fix IS DISTINCT FROM gps_fix
              OR epoch-previous_epoch>60 OR next_epoch-epoch>60
            ORDER BY device_id,event_time,received_at,id LIMIT 200001
            """;
        return FleetReadScope.bounded(jdbc.query(sql,new MapSqlParameterSource("ids",ids).addValue("from",Timestamp.from(from)).addValue("to",Timestamp.from(to)),
            (r,i)->new Sample(r.getObject("id",UUID.class),r.getObject("device_id",UUID.class),r.getTimestamp("event_time").toInstant(),r.getTimestamp("received_at").toInstant(),(Double)r.getObject("latitude"),(Double)r.getObject("longitude"),(Double)r.getObject("speed_kph"),(Boolean)r.getObject("ignition"),(Integer)r.getObject("voltage_mv"),(Boolean)r.getObject("gps_fix"))),200000);
    }
    private List<Map<String,Object>> intervals(String kind,List<Sample> samples,List<DeviceEntity> fleet,Instant from,Instant to){
        var rows=new ArrayList<Map<String,Object>>();for(var device:fleet){var points=samples.stream().filter(sample->sample.device().equals(device.getId())).toList();long observed=0,engine=0,online=0;Map<String,Object> session=null;
            for(int i=0;i<points.size();i++){var point=points.get(i);var next=i+1<points.size()?points.get(i+1).time():to;long duration=Math.max(0,Duration.between(point.time(),next).getSeconds());online+=Math.min(900,duration);boolean known=duration<=900&&point.ignition()!=null;if(known){observed+=duration;if(point.ignition())engine+=duration;}
                if(!Set.of("stops-idle","parking").contains(kind))continue;String state=point.speed()!=null&&point.speed()<=5&&known?(Boolean.TRUE.equals(point.ignition())?"IDLE":"PARKED"):null;if(kind.equals("parking")&&"IDLE".equals(state))state=null;
                if(state==null){session=null;continue;}if(session==null||!state.equals(session.get("status"))){session=base(device);session.put("id",point.id());session.put("time",point.time());session.put("status",state);session.put("durationSeconds",0L);session.put("latitude",point.lat());session.put("longitude",point.lng());rows.add(session);}session.put("endedAt",next);session.put("durationSeconds",((Number)session.get("durationSeconds")).longValue()+duration);
            }
            if(kind.equals("engine-hours")){var row=base(device);row.put("engineHours",engine/3600d);row.put("observedSeconds",observed);row.put("unknownSeconds",Math.max(0,Duration.between(from,to).getSeconds()-observed));rows.add(row);}
            if(kind.equals("connectivity")){long period=Duration.between(from,to).getSeconds();var row=base(device);row.put("onlineSeconds",online);row.put("offlineSeconds",Math.max(0,period-online));row.put("uptimePercent",period==0?null:online*100d/period);row.put("time",points.isEmpty()?null:points.get(points.size()-1).time());rows.add(row);}
        }return rows;
    }
    private List<Map<String,Object>> visits(String kind,List<Sample> samples,Map<UUID,DeviceEntity> fleet){
        var rows=new ArrayList<Map<String,Object>>();for(var device:fleet.values()){
            var points=samples.stream().filter(sample->sample.device().equals(device.getId())&&sample.lat()!=null&&sample.lng()!=null&&!Boolean.FALSE.equals(sample.fix())).toList();
            var shapes=new ArrayList<java.util.Map.Entry<String,java.util.function.Predicate<Sample>>>();
            if(device.getOrganisation()==null)continue;
            if(kind.equals("geofence-activity"))for(var zone:zones.findByOrganisationIdAndActiveTrue(device.getOrganisation().getId()))shapes.add(Map.entry(zone.getName(),point->inside(zone,point.lat(),point.lng())));
            else for(var place:places.findByOrganisationIdOrderByNameAsc(device.getOrganisation().getId()))if(place.isActive())shapes.add(Map.entry(place.getName(),point->distance(point.lat(),point.lng(),place.getLatitude(),place.getLongitude())<=place.getRadiusM()));
            if(shapes.size()>500)throw new BadRequestException("Select an account with at most 500 places per synchronous report");
            for(var shape:shapes){Map<String,Object> visit=null;Sample previous=null;for(var point:points){boolean within=shape.getValue().test(point);boolean gap=previous!=null&&Duration.between(previous.time(),point.time()).getSeconds()>900;if(gap)visit=null;if(within){if(visit==null){visit=base(device);visit.put("id",point.id()+":"+shape.getKey());visit.put("place",shape.getKey());visit.put("time",point.time());visit.put("status","OBSERVED_INSIDE");visit.put("durationSeconds",0L);rows.add(visit);}visit.put("endedAt",point.time());visit.put("durationSeconds",Duration.between((Instant)visit.get("time"),point.time()).getSeconds());}else if(visit!=null){visit.put("status","EXIT_OBSERVED");visit=null;}previous=point;}}
        }return rows;
    }
    private List<Map<String,Object>> groups(String kind,Instant from,Instant to,List<UUID> accounts,List<DeviceEntity> fleet){
        String source=kind.equals("group-exceptions-by-group")?"unit-exception":kind.equals("group-connectivity")?"connectivity":kind.equals("group-daily-distance")?"distance-speed":"mileage";
        var values=rows(source,from,to,accounts);var orgs=fleet.stream().filter(device->device.getOrganisation()!=null).map(device->device.getOrganisation().getId()).distinct().toList();if(orgs.isEmpty())return List.of();var result=new ArrayList<Map<String,Object>>();
        for(var group:records.findByOrganisationIdInAndRecordTypeOrderByUpdatedAtDesc(orgs,"VEHICLE_GROUP")){if(!group.isActive())continue;try{var plates=new HashSet<String>();mapper.readTree(group.getPayload()).path("vehicles").forEach(value->plates.add(value.asText().toLowerCase(Locale.ROOT)));var members=fleet.stream().filter(device->device.getOrganisation()!=null&&group.getOrganisation().getId().equals(device.getOrganisation().getId())&&plates.contains(String.valueOf(device.getVehiclePlate()).toLowerCase(Locale.ROOT))).map(DeviceEntity::getId).toList();var selected=values.stream().filter(row->members.contains(row.get("deviceId"))).toList();if(kind.equals("group-daily-distance")){for(var value:selected){var row=new LinkedHashMap<>(value);row.put("group",group.getName());row.put("id",group.getId()+":"+value.get("id"));result.add(row);}}else{var row=new LinkedHashMap<String,Object>();row.put("id",group.getId());row.put("group",group.getName());row.put("distanceKm",0d);row.put("tripCount",0L);for(var value:selected){sum(row,value,"distanceKm");sum(row,value,"tripCount");}row.put("eventCount",kind.equals("group-exceptions-by-group")?selected.size():null);row.put("uptimePercent",kind.equals("group-connectivity")?selected.stream().map(value->value.get("uptimePercent")).filter(Number.class::isInstance).mapToDouble(value->((Number)value).doubleValue()).average().orElse(0):null);result.add(row);}}catch(com.fasterxml.jackson.core.JsonProcessingException ex){throw new IllegalStateException("Group data could not be read",ex);}}
        return result;
    }
    private List<Map<String,Object>> sql(String sql,MapSqlParameterSource params,Map<UUID,DeviceEntity> fleet){return FleetReadScope.bounded(jdbc.query(sql,params,(r,i)->{var device=fleet.get(r.getObject("device_id",UUID.class));var row=base(device);var meta=r.getMetaData();for(int column=1;column<=meta.getColumnCount();column++){String key=meta.getColumnLabel(column).toLowerCase(Locale.ROOT);String camel=java.util.regex.Pattern.compile("_([a-z])").matcher(key).replaceAll(match->match.group(1).toUpperCase(Locale.ROOT));Object value=r.getObject(column);row.put(camel,value instanceof Timestamp timestamp?timestamp.toInstant():value);}return row;}),10000);}
    private static Map<String,Object> base(DeviceEntity device){var row=new LinkedHashMap<String,Object>();row.put("id",device.getId());row.put("deviceId",device.getId());row.put("vehiclePlate",device.getVehiclePlate()==null?device.getName():device.getVehiclePlate());row.put("imei",device.getImei());row.put("organisationId",device.getOrganisation()==null?null:device.getOrganisation().getId());return row;}
    private static void sum(Map<String,Object> total,Map<String,Object> row,String key){Object a=total.get(key),b=row.get(key);total.put(key,a instanceof Number x&&b instanceof Number y?x.doubleValue()+y.doubleValue():null);}
    private GeofenceEntity zoneAt(List<GeofenceEntity> zones,Sample point){return zones.stream().filter(zone->inside(zone,point.lat(),point.lng())).findFirst().orElse(null);}
    private boolean inside(GeofenceEntity zone,double lat,double lng){if(zone.getGeofenceType()==GeofenceEntity.GeofenceType.CIRCLE)return zone.getCenterLat()!=null&&zone.getCenterLng()!=null&&zone.getRadiusM()!=null&&distance(lat,lng,zone.getCenterLat(),zone.getCenterLng())<=zone.getRadiusM();try{return GeofenceGeometry.covers(mapper,zone.getGeometryJson(),lat,lng);}catch(IllegalArgumentException invalid){return false;}}
    private static double distance(double lat,double lng,double otherLat,double otherLng){double a=Math.sin(Math.toRadians(otherLat-lat)/2),b=Math.sin(Math.toRadians(otherLng-lng)/2),v=a*a+Math.cos(Math.toRadians(lat))*Math.cos(Math.toRadians(otherLat))*b*b;return 6371000*2*Math.atan2(Math.sqrt(v),Math.sqrt(Math.max(0,1-v)));}
}
