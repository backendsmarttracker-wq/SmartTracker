package com.trackpro.service;

import com.trackpro.exception.*;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.FuelDetection;
import com.trackpro.repository.FuelDetectionRepository;
import com.trackpro.security.*;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FuelEventReviewService {
    private final FuelDetectionRepository events;private final FleetReadScope scope;private final DeviceDirectoryService directory;
    private final DeviceLicenceGate licences;private final JdbcTemplate jdbc;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entities;
    @org.springframework.beans.factory.annotation.Autowired private FuelEventAlertLifecycle alertLifecycle;
    public FuelEventReviewService(FuelDetectionRepository events,FleetReadScope scope,DeviceDirectoryService directory,DeviceLicenceGate licences,JdbcTemplate jdbc){this.events=events;this.scope=scope;this.directory=directory;this.licences=licences;this.jdbc=jdbc;}
    public record Row(UUID id,UUID sensorId,UUID deviceId,String vehicle,Instant time,String type,String status,double detectedLiters,
                      Double confirmedLiters,double beforeLiters,double afterLiters,String reason,Instant reviewedAt){}
    @Transactional(readOnly=true)
    public List<Row> list(Instant from,Instant to,List<UUID> selected,UUID vehicle){
        FuelReportService.validatePeriod(from,to);
        var sensors=scope.devices(selected,"fuel","sensors").stream().filter(sensor->vehicle==null||vehicle.equals(sensor.getId())||sensor.getGatewayDevice()!=null&&vehicle.equals(sensor.getGatewayDevice().getId())).toList();
        if(sensors.isEmpty())return List.of();
        return FleetReadScope.bounded(events.period(sensors.stream().map(com.trackpro.model.DeviceEntity::getId).toList(),from,to,PageRequest.of(0,1001)),1000).stream().map(FuelEventReviewService::row).toList();
    }
    public record Review(String status,String reason){}
    @Transactional
    public Row review(UUID id,Review request){
        if(!Set.of("FALSE","CONFIRMED").contains(request.status()==null?"":request.status())||request.reason()==null||request.reason().isBlank()||request.reason().length()>500)throw new BadRequestException("Choose Confirmed or False and provide a review reason (maximum 500 characters)");
        var event=events.findById(id).orElseThrow(()->new NotFoundException("Fuel event not found"));
        var sensor=directory.require(event.device.getId(),PlatformCapability.DEVICE_MANAGE);licences.require(sensor.getId(),"fuel");
        if(sensor.getOrganisation()==null||!sensor.getOrganisation().getId().equals(event.organisationId))throw new NotFoundException("Fuel event not found");
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",sensor.getId());
        // Refresh after the tank lock so a concurrent automatic confirmation cannot overwrite review history.
        entities.refresh(event,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        directory.require(event.device.getId(),PlatformCapability.DEVICE_MANAGE);licences.require(event.device.getId(),"fuel");
        if(event.device.getOrganisation()==null||!event.organisationId.equals(event.device.getOrganisation().getId())||event.device.getDataVisibleFrom()!=null&&event.eventTime.isBefore(event.device.getDataVisibleFrom()))throw new NotFoundException("Fuel event not found");
        var actual=event.status;
        jdbc.update("INSERT INTO fuel_event_reviews(id,event_id,actor_id,previous_status,new_status,reason) VALUES(?,?,?,?,?,?)",UUID.randomUUID(),id,CurrentUser.userId(),actual,request.status(),request.reason().trim());
        event.status=request.status();event.reason="Operator review: "+request.reason().trim().substring(0,Math.min(220,request.reason().trim().length()));
        if("CONFIRMED".equals(event.status)&&event.volumeLiters<=0)event.volumeLiters=event.detectedLiters;
        event.reviewedBy=CurrentUser.userId();event.reviewedAt=Instant.now();events.saveAndFlush(event);
        alertLifecycle.synchronize(event);
        return row(event);
    }
    public static Row row(FuelDetection e){var vehicle=e.device.getGatewayDevice()==null?e.device:e.device.getGatewayDevice();return new Row(e.id,e.device.getId(),vehicle.getId(),vehicle.getVehiclePlate()==null?vehicle.getName():vehicle.getVehiclePlate(),e.eventTime,e.eventType,e.status,e.detectedLiters,"CONFIRMED".equals(e.status)?e.volumeLiters:null,e.beforeLiters,e.afterLiters,e.reason,e.reviewedAt);}
}
