package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.FuelAnalyticsRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.repository.TripRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class FuelReportService {
    private final FleetReadScope scope;private final FuelAnalyticsRepository fuel;
    private final TelemetryEventRepository telemetry;private final TripRepository trips;
    public FuelReportService(FleetReadScope scope,FuelAnalyticsRepository fuel,TelemetryEventRepository telemetry,TripRepository trips){this.scope=scope;this.fuel=fuel;this.telemetry=telemetry;this.trips=trips;}
    public record Column(String key,String label,boolean numeric) {}
    public record Definition(String kind,String title,String note,List<Column> columns) {}
    private static Column c(String key,String label){return new Column(key,label,false);}private static Column n(String key,String label){return new Column(key,label,true);}
    public static Definition definition(String kind){return switch(kind){
        case "fuel-refuels" -> new Definition(kind,"Refuels","Confirmed volumes exclude pending and false events. Detection evidence remains in the event log.",List.of(c("vehiclePlate","Vehicle"),c("time","Date and time"),n("volumeLiters","Volume (L)"),n("beforeLiters","Before (L)"),n("afterLiters","After (L)"),c("sensor","Sensor"),c("status","Review")));
        case "fuel-drains" -> new Definition(kind,"Drains & theft","A drain flag requires review and does not establish theft.",List.of(c("vehiclePlate","Vehicle"),c("time","Date and time"),n("volumeLiters","Loss (L)"),n("beforeLiters","Before (L)"),n("afterLiters","After (L)"),c("status","Review")));
        case "fuel-consumption" -> new Definition(kind,"Consumption","Opening minus closing fuel, plus confirmed refuels and minus confirmed physical drains. Uncertain coverage stays unavailable.",List.of(c("vehiclePlate","Vehicle"),n("usedLiters","Estimated used (L)"),n("distanceKm","Recorded distance (km)"),n("litersPer100Km","L/100 km"),n("samples","Readings")));
        case "fuel-forecast" -> new Definition(kind,"Range forecast","Range uses the observed consumption rate for this period; insufficient data stays unavailable.",List.of(c("vehiclePlate","Vehicle"),n("lastLiters","Last recorded fuel (L)"),n("rangeKm","Estimated range (km)"),n("litersPer100Km","L/100 km"),c("status","Status")));
        case "fuel-trips" -> new Definition(kind,"Trip fuel efficiency","Observed fuel use and odometer distance between each trip's recorded start and end.",List.of(c("vehiclePlate","Vehicle"),c("driver","Driver"),c("time","Trip started"),n("distanceKm","Distance (km)"),n("usedLiters","Observed use (L)"),n("litersPer100Km","L/100 km")));
        case "fuel-drivers" -> new Definition(kind,"Consumption by driver","Totals include recorded trips with sufficient fuel and odometer samples.",List.of(c("driver","Driver"),n("tripCount","Trips"),n("distanceKm","Observed distance (km)"),n("usedLiters","Observed use (L)"),n("litersPer100Km","L/100 km")));
        default -> throw new NotFoundException("Report not found");};}
    @org.springframework.transaction.annotation.Transactional(readOnly=true)
    public List<Map<String,Object>> rows(String kind,Instant from,Instant to,List<UUID> organisationIds){
        definition(kind);validatePeriod(from,to);
        var sensors=scope.devices(organisationIds,"fuel","sensors");
        if(sensors.isEmpty())return List.of();
        var bySensor=new HashMap<UUID,DeviceEntity>();sensors.forEach(sensor->bySensor.put(sensor.getId(),sensor));var ids=sensors.stream().map(DeviceEntity::getId).toList();
        if(kind.equals("fuel-refuels")||kind.equals("fuel-drains")){
            return fuel.events(ids,from,to).stream().filter(event->kind.equals("fuel-refuels")?event.changeLiters()>0:event.changeLiters()<0).map(event->{var sensor=bySensor.get(event.sensorId());var vehicle=vehicle(sensor);var row=base(vehicle);row.put("id",event.id());row.put("time",event.time());row.put("volumeLiters","CONFIRMED".equals(event.status())?Math.abs(event.changeLiters()):null);row.put("beforeLiters",event.beforeLiters());row.put("afterLiters",event.afterLiters());row.put("sensor",sensor.getName());row.put("status",event.status());return row;}).toList();
        }
        if(kind.equals("fuel-trips")||kind.equals("fuel-drivers")){
            var vehicles=sensors.stream().map(FuelReportService::vehicle).distinct().map(DeviceEntity::getId).toList();var rows=new ArrayList<Map<String,Object>>();
            for(var trip:FleetReadScope.bounded(trips.findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(vehicles,from,to,org.springframework.data.domain.PageRequest.of(0,1001)),1000)){
                var end=trip.getEndedAt()==null?to:trip.getEndedAt().isAfter(to)?to:trip.getEndedAt();if(!trip.getStartedAt().isBefore(end))continue;
                var tripSensors=sensors.stream().filter(sensor->vehicle(sensor).getId().equals(trip.getDevice().getId())).map(DeviceEntity::getId).toList();
                var driver=trip.getDriver();if(driver!=null&&(driver.getOrganisation()==null||trip.getDevice().getOrganisation()==null||!driver.getOrganisation().getId().equals(trip.getDevice().getOrganisation().getId())))driver=null;
                var summaries=fuel.summaries(tripSensors,trip.getStartedAt(),end);Double used=summaries.size()==tripSensors.size()&&summaries.stream().allMatch(summary->summary.usedLiters()!=null)?summaries.stream().filter(summary->summary.usedLiters()!=null).mapToDouble(summary->summary.usedLiters()).sum():null;
                var distance=distance(List.of(trip.getDevice().getId()),trip.getStartedAt(),end).get(trip.getDevice().getId());var row=base(trip.getDevice());row.put("id",trip.getId());row.put("time",trip.getStartedAt());row.put("driver",driver==null?"Unassigned":driver.getDisplayName());row.put("driverId",driver==null?"unassigned":driver.getId().toString());row.put("usedLiters",used);row.put("distanceKm",distance);row.put("litersPer100Km",used!=null&&distance!=null&&distance>0?used/distance*100:null);rows.add(row);
            }
            if(kind.equals("fuel-trips"))return rows;
            var drivers=new LinkedHashMap<String,Map<String,Object>>();for(var row:rows){String driverId=String.valueOf(row.get("driverId"));var group=drivers.computeIfAbsent(driverId,key->{var item=new LinkedHashMap<String,Object>();item.put("id",key);item.put("driver",row.get("driver"));item.put("tripCount",0);item.put("distanceKm",null);item.put("usedLiters",null);return item;});group.put("tripCount",((Number)group.get("tripCount")).intValue()+1);for(String key:List.of("distanceKm","usedLiters")){if(row.get("distanceKm")!=null&&row.get("usedLiters")!=null)group.put(key,(group.get(key)==null?0:((Number)group.get(key)).doubleValue())+((Number)row.get(key)).doubleValue());}}
            drivers.values().forEach(group->{var used=(Number)group.get("usedLiters");var km=(Number)group.get("distanceKm");group.put("litersPer100Km",used!=null&&km!=null&&km.doubleValue()>0?used.doubleValue()/km.doubleValue()*100:null);});return new ArrayList<>(drivers.values());
        }
        var grouped=new LinkedHashMap<UUID,Map<String,Object>>();
        for(var summary:fuel.summaries(ids,from,to)){var sensor=bySensor.get(summary.sensorId());var vehicle=vehicle(sensor);var row=grouped.computeIfAbsent(vehicle.getId(),key->{var value=base(vehicle);value.put("usedLiters",null);value.put("lastLiters",0d);value.put("tankCapacity",0d);value.put("samples",0L);value.put("observedTanks",0);value.put("usableTanks",0);return value;});
            row.put("observedTanks",((Number)row.get("observedTanks")).intValue()+1);if(summary.usedLiters()!=null)row.put("usableTanks",((Number)row.get("usableTanks")).intValue()+1);if(summary.usedLiters()!=null)row.put("usedLiters",(row.get("usedLiters")==null?0:((Number)row.get("usedLiters")).doubleValue())+summary.usedLiters());row.put("lastLiters",row.get("lastLiters")==null||summary.lastLiters()==null?null:((Number)row.get("lastLiters")).doubleValue()+summary.lastLiters());row.put("tankCapacity",((Number)row.get("tankCapacity")).doubleValue()+(sensor.getTankCapacityLiters()==null?0:sensor.getTankCapacityLiters()));row.put("samples",((Number)row.get("samples")).longValue()+summary.samples());}
        var distances=distance(new ArrayList<>(grouped.keySet()),from,to);
        grouped.forEach((id,row)->{long expected=sensors.stream().filter(sensor->vehicle(sensor).getId().equals(id)).count();boolean complete=((Number)row.get("observedTanks")).longValue()==expected&&row.get("lastLiters")!=null;if(((Number)row.get("usableTanks")).longValue()!=expected)row.put("usedLiters",null);if(!complete)row.put("lastLiters",null);Double km=distances.get(id);var used=(Number)row.get("usedLiters");row.put("distanceKm",km);Double rate=used!=null&&km!=null&&km>0?used.doubleValue()/km*100:null;row.put("litersPer100Km",rate);row.put("rangeKm",complete&&rate!=null&&rate>0?((Number)row.get("lastLiters")).doubleValue()/rate*100:null);double capacity=((Number)row.get("tankCapacity")).doubleValue();row.put("status",!complete?"INCOMPLETE":capacity>0&&((Number)row.get("lastLiters")).doubleValue()/capacity<.15?"LOW":"RECORDED");});
        return new ArrayList<>(grouped.values());
    }
    public static void validatePeriod(Instant from,Instant to){if(!from.isBefore(to)||Duration.between(from,to).compareTo(Duration.ofDays(31))>0)throw new BadRequestException("Choose a period of at most 31 days with the start before the end");}
    private Map<UUID,Double> distance(List<UUID> ids,Instant from,Instant to){var result=new HashMap<UUID,Double>();if(!ids.isEmpty())telemetry.aggregateMileage(ids,from,to).forEach(value->{if(value.getSampleCount()!=null&&value.getSampleCount()>=2&&value.getDistanceM()!=null)result.put(value.getDeviceId(),value.getDistanceM()/1000d);});return result;}
    private static DeviceEntity vehicle(DeviceEntity sensor){return sensor.getGatewayDevice()==null?sensor:sensor.getGatewayDevice();}
    private static Map<String,Object> base(DeviceEntity vehicle){var row=new LinkedHashMap<String,Object>();row.put("id",vehicle.getId());row.put("deviceId",vehicle.getId());row.put("vehiclePlate",vehicle.getVehiclePlate()==null?vehicle.getName():vehicle.getVehiclePlate());row.put("imei",vehicle.getImei());row.put("organisationId",vehicle.getOrganisation()==null?null:vehicle.getOrganisation().getId());return row;}
}
