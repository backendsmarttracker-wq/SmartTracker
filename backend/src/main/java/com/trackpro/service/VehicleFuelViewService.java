package com.trackpro.service;

import com.trackpro.dto.telemetry.FuelReadingDto;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.repository.*;
import com.trackpro.security.PlatformCapability;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @Transactional(readOnly=true)
public class VehicleFuelViewService {
    private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;private final DeviceRepository devices;
    private final FuelReadingRepository readings;private final FuelAnalyticsRepository analytics;private final VehicleFuelSnapshotService snapshots;private final FuelEventReviewService events;
    public VehicleFuelViewService(DeviceDirectoryService directory,DeviceLicenceGate licences,DeviceRepository devices,FuelReadingRepository readings,FuelAnalyticsRepository analytics,VehicleFuelSnapshotService snapshots,FuelEventReviewService events){this.directory=directory;this.licences=licences;this.devices=devices;this.readings=readings;this.analytics=analytics;this.snapshots=snapshots;this.events=events;}
    public record Tank(UUID id,String name,List<FuelReadingDto> readings,boolean truncated,Instant configurationAt,boolean subtractDrains){}
    public record View(VehicleFuelSnapshotService.Snapshot snapshot,Double consumedLiters,long refuelCount,long drainCount,List<FuelEventReviewService.Row> events,List<Tank> tanks){}
    public View view(UUID id,Instant from,Instant to){
        FuelReportService.validatePeriod(from,to);var tracker=directory.require(id,PlatformCapability.DEVICE_READ);licences.require(id,"fuel");
        var sensors=new ArrayList<>(devices.findByGatewayDeviceIdAndDeviceTypeIgnoreCase(id,"Fuel Sensor",PageRequest.of(0,201)).stream().filter(d->d.getOrganisation()!=null&&tracker.getOrganisation()!=null&&d.getOrganisation().getId().equals(tracker.getOrganisation().getId())).toList());
        if(sensors.isEmpty()&&readings.findTopByDeviceIdOrderByEventTimeDesc(id).isPresent())sensors.add(tracker);
        if(sensors.size()>200)throw new com.trackpro.exception.BadRequestException("Select at most 200 fuel inputs per tracker");
        var ids=sensors.stream().map(com.trackpro.model.DeviceEntity::getId).toList();var totals=analytics.summaries(ids,from,to);
        Double used=totals.size()==ids.size()&&!ids.isEmpty()&&totals.stream().allMatch(row->row.usedLiters()!=null)?totals.stream().mapToDouble(row->row.usedLiters()).sum():null;
        var eventRows=events.list(from,to,null,id);
        var tanks=sensors.stream().map(sensor->{var rows=readings.findHistory(sensor.getId(),from,to,PageRequest.of(0,1001));return new Tank(sensor.getId(),sensor.getName(),rows.stream().limit(1000).map(f->new FuelReadingDto(f.getId(),f.getDevice().getId(),f.getEventTime(),f.getReceivedAt(),f.getFuelLevelPct(),f.getFuelLiters(),f.getTemperatureC(),f.getTankId(),f.getRawLevel(),f.getSensorBatteryMv(),f.getSensorMac())).toList(),rows.size()>1000,sensor.getFuelConfigurationAt(),sensor.isFuelSubtractDrains());}).toList();
        return new View(snapshots.snapshots(List.of(id),Set.of(id)).get(id),used,eventRows.stream().filter(row->"CONFIRMED".equals(row.status())&&"REFUEL".equals(row.type())).count(),eventRows.stream().filter(row->"CONFIRMED".equals(row.status())&&"DRAIN".equals(row.type())).count(),eventRows,tanks);
    }
}
