package com.trackpro.service;

import com.trackpro.alert.*;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertService;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class FuelDetectionService {
    private final FuelDetectionRepository events;private final JdbcTemplate jdbc;private final AlertService alerts;
    public FuelDetectionService(FuelDetectionRepository events,JdbcTemplate jdbc,AlertService alerts){this.events=events;this.jdbc=jdbc;this.alerts=alerts;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void observe(FuelReading sample){
        var sensor=sample.getDevice();var account=sensor.getOrganisation();Double liters=sample.getFuelLiters();
        if(account==null||liters==null||!Double.isFinite(liters)||liters<0)return;
        // All event producers and manual review serialize on the physical tank's sensor record.
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",sensor.getId());
        double threshold=Math.max(5,Optional.ofNullable(sensor.getTankCapacityLiters()).orElse(0d)*.05);
        var candidate=events.pendingBefore(sensor.getId(),sample.getEventTime(),org.springframework.data.domain.PageRequest.of(0,1)).stream().findFirst().orElse(null);
        if(candidate!=null&&Duration.between(candidate.eventTime,sample.getEventTime()).compareTo(Duration.ofMinutes(30))>0){
            candidate.status="UNCONFIRMED";candidate.reason="Evidence window ended without confirmation; manual review remains available";events.saveAndFlush(candidate);candidate=null;
        }
        if(candidate!=null){
            if(!sample.getEventTime().isAfter(candidate.lastSampleAt))return;
            Double motionSpeed=motionSpeed(sensor,sample.getEventTime());
            if(motionSpeed!=null&&motionSpeed>3)candidate.drivingSamples++;
            boolean corroborated=candidate.stationary&&(!"REFUEL".equals(candidate.eventType)||candidate.drivingSamples>=3);
            var verdict=FuelEventEvidence.next(candidate.beforeLiters,candidate.afterLiters,liters,threshold,candidate.eventTime,candidate.lastSampleAt,
                candidate.stableSince,sample.getEventTime(),candidate.evidenceCount,candidate.coverageGap,corroborated);
            candidate.afterLiters=liters;candidate.volumeLiters=Math.abs(liters-candidate.beforeLiters);candidate.status=verdict.status();candidate.reason=verdict.reason();
            candidate.lastSampleAt=sample.getEventTime();candidate.stableSince=verdict.stableSince();candidate.evidenceCount=verdict.count();candidate.coverageGap=verdict.gap();
            if("PENDING".equals(candidate.status)&&candidate.stationary&&"REFUEL".equals(candidate.eventType)&&candidate.drivingSamples<3)candidate.reason="Awaiting follow-up driving readings to exclude parked tilt or settling";
            events.save(candidate);
            if("CONFIRMED".equals(candidate.status))confirmedAlert(candidate);
            return;
        }
        var previous=jdbc.queryForList("""
            SELECT fuel_liters,event_time FROM fuel_readings WHERE device_id=? AND event_time<? AND event_time>=?
              AND event_time>=? AND fuel_liters IS NOT NULL AND fuel_liters>=0 ORDER BY event_time DESC,received_at DESC,id DESC LIMIT 10
            """,sensor.getId(),Timestamp.from(sample.getEventTime()),Timestamp.from(sample.getEventTime().minusSeconds(300)),Timestamp.from(sensor.getDataVisibleFrom()==null?Instant.EPOCH:sensor.getDataVisibleFrom()));
        var clocks=new HashSet<Object>();previous=previous.stream().filter(row->clocks.add(row.get("event_time"))).limit(3).toList();
        if(previous.size()<2||events.existsByReadingId(sample.getId())||!events.covering(sensor.getId(),sample.getEventTime(),org.springframework.data.domain.PageRequest.of(0,1)).isEmpty())return;
        var values=previous.stream().map(row->((Number)row.get("fuel_liters")).doubleValue()).sorted().toList();
        double baseline=values.get(values.size()/2);
        if(values.get(values.size()-1)-values.get(0)>Math.max(1,threshold*.2)||Math.abs(liters-baseline)<threshold)return;
        var event=new FuelDetection();event.id=UUID.randomUUID();event.device=sensor;event.organisationId=account.getId();event.readingId=sample.getId();
        event.eventTime=sample.getEventTime();event.lastSampleAt=sample.getEventTime();event.stableSince=sample.getEventTime();event.beforeLiters=baseline;event.afterLiters=liters;
        event.volumeLiters=Math.abs(liters-baseline);event.detectedLiters=event.volumeLiters;event.eventType=liters>baseline?"REFUEL":"DRAIN";event.status="PENDING";event.evidenceCount=1;
        Double motion=motionSpeed(sensor,sample.getEventTime());event.stationary=motion!=null&&motion>=0&&motion<=3;
        event.reason=event.stationary?"Level change detected; waiting for follow-up evidence":"Level change detected; stationary onset requires review";
        events.save(event);
    }
    private Double motionSpeed(DeviceEntity sensor,Instant at){
        UUID tracker=sensor.getGatewayDevice()==null?sensor.getId():sensor.getGatewayDevice().getId();
        var rows=jdbc.queryForList("SELECT speed_kph FROM telemetry_events WHERE device_id=? AND event_time<=? AND event_time>=? AND latitude IS NOT NULL AND gps_fix IS DISTINCT FROM false ORDER BY event_time DESC,received_at DESC,id DESC LIMIT 1",tracker,Timestamp.from(at),Timestamp.from(at.minusSeconds(90)));
        return !rows.isEmpty()&&rows.get(0).get("speed_kph") instanceof Number n?n.doubleValue():null;
    }
    private void confirmedAlert(FuelDetection event){
        var d=event.device;
        if(!licences.permits(d.getId(),"fuel")||event.lastSampleAt.isBefore(Instant.now().minusSeconds(300)))return;
        boolean drain="DRAIN".equals(event.eventType);
        alerts.fire(AlertEvent.builder().deviceId(d.getId()).imei(d.getImei()).orgId(event.organisationId)
            .alertType(drain?AlertType.FUEL_DRAINAGE:AlertType.FUEL_REFUEL).severity(drain?AlertSeverity.HIGH:AlertSeverity.LOW).alertTime(event.lastSampleAt)
            .message(String.format("Confirmed %s of %.1f L. Event %s",drain?"fuel loss; investigate the cause":"refuel",event.volumeLiters,event.id)).build());
    }
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.licensing.DeviceLicenceGate licences;
}
