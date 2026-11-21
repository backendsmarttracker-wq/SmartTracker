package com.trackpro.service;

import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.CurrentUser;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FleetTripService {
    public record Filter(Instant from,Instant to,List<UUID> organisationIds,UUID deviceId,String search,
            String status,double minDistanceKm,int minDurationMinutes,String group,String timeZone) {}
    public record Row(String id,UUID deviceId,String vehiclePlate,String deviceName,String driverName,
            Instant startedAt,Instant endedAt,String status,Double distanceKm,long durationSeconds,
            long tripCount,String day,long samples) {}
    public record Result(List<Row> content,long totalElements,int totalPages,int number,int size,
            long tripCount,Double distanceKm,long durationSeconds) {}
    private final FleetReadScope scope;
    private final TripRepository trips;private final TelemetryEventRepository telemetry;
    public FleetTripService(FleetReadScope scope,TripRepository trips,TelemetryEventRepository telemetry){this.scope=scope;this.trips=trips;this.telemetry=telemetry;}

    @Transactional(readOnly=true)
    public List<Row> rows(Filter filter) {
        validate(filter);
        var accessible=scope.devices(filter.organisationIds(),"history","vehicles");
        var ids=accessible.stream().filter(device->filter.deviceId()==null||device.getId().equals(filter.deviceId()))
                .filter(device->filter.organisationIds()==null||device.getOrganisation()!=null&&filter.organisationIds().contains(device.getOrganisation().getId()))
                .map(DeviceEntity::getId).toList();
        if(ids.isEmpty()){if(filter.deviceId()!=null&&accessible.stream().noneMatch(device->device.getId().equals(filter.deviceId())))throw new NotFoundException("Vehicle not found");return List.of();}
        var records=trips.findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(ids,filter.from(),filter.to(),PageRequest.of(0,10001))
                .stream().filter(trip->trip.getStartedAt().isBefore(filter.to())).toList();
        if(records.size()>10000)throw new BadRequestException("This period contains more than 10,000 trips. Choose a shorter period or a vehicle.");
        if(records.isEmpty())return List.of();
        Map<UUID,TelemetryEventRepository.TripMileage> mileage=new HashMap<>();
        Instant metricEnd=filter.to().isBefore(Instant.now())?filter.to():Instant.now();
        var tripIds=records.stream().map(TripEntity::getId).toList();
        telemetry.aggregateTripMileage(tripIds,metricEnd).forEach(value->mileage.put(value.getTripId(),value));
        // Trackers without an odometer (e.g. GT06) get GPS distance instead of an unavailable distance.
        var withoutOdometer=tripIds.stream().filter(id->{var reading=mileage.get(id);return reading==null||reading.getSamples()==null||reading.getSamples()<2||reading.getDistanceM()==null;}).toList();
        if(!withoutOdometer.isEmpty())telemetry.aggregateTripGpsDistance(withoutOdometer,metricEnd).forEach(value->mileage.put(value.getTripId(),value));
        var zone=ZoneId.of(filter.timeZone());String search=filter.search().trim().toLowerCase(Locale.ROOT);
        var result=new ArrayList<Row>();
        for(var trip:records){
            var device=trip.getDevice();var driver=trip.getDriver();
            if(driver!=null&&(driver.getOrganisation()==null||device.getOrganisation()==null||!driver.getOrganisation().getId().equals(device.getOrganisation().getId())))driver=null;
            String plate=device.getVehiclePlate(),name=device.getName(),driverName=driver==null?null:driver.getDisplayName();
            if(!search.isEmpty()&&!String.join(" ",safe(plate),safe(name),safe(driverName),safe(device.getImei())).toLowerCase(Locale.ROOT).contains(search))continue;
            if(!filter.status().isBlank()&&!trip.getStatus().equals(filter.status()))continue;
            Instant end=trip.getEndedAt()==null||trip.getEndedAt().isAfter(metricEnd)?metricEnd:trip.getEndedAt();
            long duration=Math.max(0,Duration.between(trip.getStartedAt(),end).getSeconds());
            var reading=mileage.get(trip.getId());long samples=reading==null?0:reading.getSamples();
            Double distance=reading==null||samples<2||reading.getDistanceM()==null?null:reading.getDistanceM()/1000d;
            if(duration<filter.minDurationMinutes()*60L||filter.minDistanceKm()>0&&(distance==null||distance<filter.minDistanceKm()))continue;
            result.add(new Row(trip.getId().toString(),device.getId(),plate,name,driverName,trip.getStartedAt(),trip.getEndedAt(),trip.getStatus(),distance,duration,1,trip.getStartedAt().atZone(zone).toLocalDate().toString(),samples));
        }
        if(filter.group().equals("trips"))return result;
        Map<String,List<Row>> groups=new LinkedHashMap<>();
        result.forEach(row->groups.computeIfAbsent(filter.group().equals("day")?row.day():row.deviceId().toString(),key->new ArrayList<>()).add(row));
        return groups.entrySet().stream().map(entry->{var group=entry.getValue();var first=group.get(0);boolean byVehicle=filter.group().equals("vehicle");return new Row(entry.getKey(),byVehicle?first.deviceId():null,byVehicle?first.vehiclePlate():null,byVehicle?first.deviceName():null,null,group.stream().map(Row::startedAt).min(Comparator.naturalOrder()).orElseThrow(),null,"SUMMARY",sumDistance(group),group.stream().mapToLong(Row::durationSeconds).sum(),group.size(),byVehicle?null:first.day(),group.stream().mapToLong(Row::samples).sum());}).toList();
    }
    public Result page(List<Row> rows,int page,int size,String sort){
        if(page<0||size<1||size>100)throw new BadRequestException("Choose a valid page and page size");
        var sorted=sorted(rows,sort);long start=(long)page*size;var content=start>=sorted.size()?List.<Row>of():sorted.subList((int)start,Math.min(sorted.size(),(int)start+size));
        return new Result(content,sorted.size(),(sorted.size()+size-1)/size,page,size,rows.stream().mapToLong(Row::tripCount).sum(),sumDistance(rows),rows.stream().mapToLong(Row::durationSeconds).sum());
    }
    public List<Row> sorted(List<Row> rows,String sort){
        String[] parts=sort.split(",");String key=parts[0];Comparator<Row> order=switch(key){
            case "startedAt"->Comparator.comparing(Row::startedAt);case "vehiclePlate"->Comparator.comparing(row->safe(row.vehiclePlate()));case "driverName"->Comparator.comparing(row->safe(row.driverName()));case "day"->Comparator.comparing(row->safe(row.day()));case "durationSeconds"->Comparator.comparingLong(Row::durationSeconds);case "distanceKm"->Comparator.comparing(Row::distanceKm,Comparator.nullsFirst(Comparator.naturalOrder()));case "tripCount"->Comparator.comparingLong(Row::tripCount);case "status"->Comparator.comparing(Row::status);default->throw new BadRequestException("Choose a valid trip sort column");};
        if(parts.length>1&&parts[1].equalsIgnoreCase("desc"))order=order.reversed();return rows.stream().sorted(order.thenComparing(Row::id)).toList();
    }
    private static Double sumDistance(List<Row> rows){return rows.stream().anyMatch(row->row.distanceKm()==null)?null:rows.stream().mapToDouble(Row::distanceKm).sum();}
    private static String safe(String value){return value==null?"":value;}
    private static void validate(Filter filter){
        if(filter.from()==null||filter.to()==null||!filter.from().isBefore(filter.to())||Duration.between(filter.from(),filter.to()).compareTo(Duration.ofDays(31))>0)throw new BadRequestException("Choose a trip period of at most 31 days");
        if(filter.search()==null||filter.search().length()>256||filter.status()==null||!List.of("","COMPLETED","IN_PROGRESS").contains(filter.status()))throw new BadRequestException("Choose valid trip filters");
        if(!Double.isFinite(filter.minDistanceKm())||filter.minDistanceKm()<0||filter.minDistanceKm()>10000||filter.minDurationMinutes()<0||filter.minDurationMinutes()>44640)throw new BadRequestException("Choose valid minimum distance and duration");
        if(filter.group()==null||!List.of("trips","day","vehicle").contains(filter.group()))throw new BadRequestException("Choose a valid trip grouping");
        try{ZoneId.of(filter.timeZone());}catch(Exception invalid){throw new BadRequestException("Choose a valid trip time zone");}
    }
}
