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
    @org.springframework.beans.factory.annotation.Autowired private EffectiveFuelPolicy policies;
    @org.springframework.beans.factory.annotation.Autowired private FuelEventAlertLifecycle alertLifecycle;
    private final FuelDetectionRepository events;private final JdbcTemplate jdbc;private final AlertService alerts;
    public FuelDetectionService(FuelDetectionRepository events,JdbcTemplate jdbc,AlertService alerts){this.events=events;this.jdbc=jdbc;this.alerts=alerts;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void observe(FuelReading sample){
        var sensor=sample.getDevice();var account=sensor.getOrganisation();Double liters=sample.getFuelLiters();
        if(account==null)return;
        if(sample.getEventTime().isBefore(FuelMeasurementBoundary.start(sensor)))return;
        // All event producers and manual review serialize on the physical tank's sensor record.
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",sensor.getId());
        if(liters==null||!Double.isFinite(liters)||liters<0){
            var pending=events.pendingBefore(sensor.getId(),sample.getEventTime(),org.springframework.data.domain.PageRequest.of(0,1)).stream().findFirst().orElse(null);
            if(pending!=null){pending.coverageGap=true;pending.reason="An invalid fuel observation interrupted confirmation; review or recovered evidence is required";events.save(pending);}
            return;
        }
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
        var recent=events.automaticInWindow(sensor.getId(),sample.getEventTime().minusSeconds(1800),sample.getEventTime(),org.springframework.data.domain.PageRequest.of(0,20));
        for(int i=recent.size()-1;i>=0;i--){
            var settled=recent.get(i);
            if(!"CONFIRMED".equals(settled.status))continue;
            if(Math.abs(liters-settled.beforeLiters)<=Math.max(1,threshold*.2)){
                Double speed=motionSpeed(sensor,sample.getEventTime());
                settled.status=speed!=null&&speed<=3?"FALSE":"UNCONFIRMED";
                settled.reason="Fuel returned to the pre-event baseline after confirmation; recovered evidence requires review";
                settled.lastSampleAt=sample.getEventTime();events.saveAndFlush(settled);alertLifecycle.synchronize(settled);return;
            }
            break;
        }
        var previous=jdbc.queryForList("""
            SELECT fuel_liters,event_time FROM fuel_readings WHERE device_id=? AND event_time<? AND event_time>=?
              AND event_time>=? ORDER BY event_time DESC,received_at DESC,id DESC LIMIT 5001
            """,sensor.getId(),Timestamp.from(sample.getEventTime()),Timestamp.from(sample.getEventTime().minusSeconds(900)),Timestamp.from(FuelMeasurementBoundary.start(sensor)));
        if(previous.size()>5000)throw new IllegalStateException("Fuel baseline exceeds the synchronous evidence bound");
        var baselineEvidence=stableBaseline(previous,threshold);
        if(baselineEvidence==null||events.existsByReadingId(sample.getId())||!events.covering(sensor.getId(),sample.getEventTime(),org.springframework.data.domain.PageRequest.of(0,1)).isEmpty())return;
        double baseline=baselineEvidence.liters();
        if(Math.abs(liters-baseline)<threshold)return;
        var policy=policies.forSensor(sensor);
        if(liters<baseline&&Duration.between(baselineEvidence.at(),sample.getEventTime()).toSeconds()>policy.windowMinutes()*60L)return;
        Double motion=motionSpeed(sensor,baselineEvidence.at());
        // Continuous fuel burn while driving is consumption. An abrupt discontinuity remains reviewable evidence.
        Double previousLiters=previous.isEmpty()?null:number(previous.get(0).get("fuel_liters"));
        if(liters<baseline&&motion!=null&&motion>3&&(previousLiters==null||previousLiters-liters<threshold))return;
        var event=new FuelDetection();event.id=UUID.randomUUID();event.device=sensor;event.organisationId=account.getId();event.readingId=sample.getId();
        event.eventTime=sample.getEventTime();event.lastSampleAt=sample.getEventTime();event.stableSince=sample.getEventTime();event.beforeLiters=baseline;event.afterLiters=liters;
        event.volumeLiters=Math.abs(liters-baseline);event.detectedLiters=event.volumeLiters;event.eventType=liters>baseline?"REFUEL":"DRAIN";event.status="PENDING";event.evidenceCount=1;
        event.baselineAt=baselineEvidence.at();
        event.stationary=motion!=null&&motion>=0&&motion<=3;
        event.reason=event.stationary?"Level change detected; waiting for follow-up evidence":"Level change detected; stationary onset requires review";
        events.save(event);
    }
    private record Baseline(double liters,Instant at){}
    private static Double number(Object value){return value instanceof Number n&&Double.isFinite(n.doubleValue())&&n.doubleValue()>=0?n.doubleValue():null;}
    private static Baseline stableBaseline(List<Map<String,Object>> newest,double threshold){
        var clocks=new HashSet<Instant>();var rows=newest.stream().filter(row->clocks.add(SqlInstant.read(row.get("event_time")))).toList();
        double noise=Math.max(1,threshold*.2);
        for(int i=0;i+1<rows.size();i++){
            Double a=number(rows.get(i).get("fuel_liters")),b=number(rows.get(i+1).get("fuel_liters"));
            if(a==null||b==null)continue;
            Instant at=SqlInstant.read(rows.get(i).get("event_time")),before=SqlInstant.read(rows.get(i+1).get("event_time"));
            if(Duration.between(before,at).toSeconds()>300)continue;
            if(Math.abs(a-b)<=Math.min(.25,noise))return new Baseline((a+b)/2,at);
            if(i+2<rows.size()){
                Double c=number(rows.get(i+2).get("fuel_liters"));
                Instant earliest=SqlInstant.read(rows.get(i+2).get("event_time"));
                if(c!=null&&Duration.between(earliest,at).toSeconds()>=60&&Duration.between(earliest,before).toSeconds()<=300&&Math.max(a,Math.max(b,c))-Math.min(a,Math.min(b,c))<=noise){
                    var values=new double[]{a,b,c};Arrays.sort(values);return new Baseline(values[1],at);
                }
            }
        }
        return null;
    }
    /** Re-read the event-time window; arriving evidence can repair gaps but never overwrite an operator's decision. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void reassess(FuelDetection event){
        if(event.reviewedAt!=null)return;
        var sensor=event.device;
        jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",sensor.getId());
        if(sensor.getOrganisation()==null||!sensor.getOrganisation().getId().equals(event.organisationId)||event.eventTime.isBefore(FuelMeasurementBoundary.start(sensor)))return;
        String original=event.status;
        double threshold=Math.max(5,Optional.ofNullable(sensor.getTankCapacityLiters()).orElse(0d)*.05);
        var baselineRows=jdbc.queryForList("SELECT fuel_liters,event_time FROM fuel_readings WHERE device_id=? AND event_time<? AND event_time>=? AND event_time>=? ORDER BY event_time DESC,received_at DESC,id DESC LIMIT 5001",sensor.getId(),Timestamp.from(event.eventTime),Timestamp.from(event.eventTime.minusSeconds(900)),Timestamp.from(FuelMeasurementBoundary.start(sensor)));
        var baseline=baselineRows.size()>5000?null:stableBaseline(baselineRows,threshold);
        var rows=jdbc.queryForList("SELECT fuel_liters,event_time FROM fuel_readings WHERE device_id=? AND event_time>=? AND event_time<=? AND NOT EXISTS(SELECT 1 FROM fuel_detections other_event WHERE other_event.device_id=? AND other_event.event_time>? AND other_event.event_time<=fuel_readings.event_time) ORDER BY event_time,received_at DESC,id DESC LIMIT 5001",sensor.getId(),Timestamp.from(event.eventTime),Timestamp.from(event.eventTime.plusSeconds(1800)),sensor.getId(),Timestamp.from(event.eventTime));
        if(baseline==null||rows.size()>5000){event.status="UNCONFIRMED";event.reason="Baseline or evidence volume requires operator review";events.saveAndFlush(event);alertLifecycle.synchronize(event);return;}
        event.beforeLiters=baseline.liters();event.baselineAt=baseline.at();event.evidenceCount=0;event.coverageGap=false;event.drivingSamples=0;
        Double motion=motionSpeed(sensor,baseline.at());event.stationary=motion!=null&&motion>=0&&motion<=3;
        event.status="PENDING";event.reason="Awaiting continuous follow-up evidence";
        var clocks=new HashSet<Instant>();
        boolean settled=false;
        for(var row:rows){
            Instant at=SqlInstant.read(row.get("event_time"));if(!clocks.add(at))continue;
            Double value=number(row.get("fuel_liters"));
            if(value==null){event.coverageGap=true;if(settled){event.status="UNCONFIRMED";event.reason="Invalid observation after confirmation requires review";}continue;}
            if(settled){
                if(Math.abs(value-event.beforeLiters)<=Math.max(1,threshold*.2)||Math.signum(value-event.beforeLiters)!=Math.signum(event.afterLiters-event.beforeLiters)){
                    Double speed=motionSpeed(sensor,at);event.status=speed!=null&&speed<=3?"FALSE":"UNCONFIRMED";
                    event.reason="Later fuel evidence returned to or crossed the pre-event baseline";event.lastSampleAt=at;break;
                }
                continue;
            }
            if(event.evidenceCount==0){
                event.afterLiters=value;event.lastSampleAt=at;event.stableSince=at;event.evidenceCount=1;
                if(Math.abs(value-event.beforeLiters)<threshold||("REFUEL".equals(event.eventType))!=(value>event.beforeLiters)){event.status="FALSE";event.reason="Recovered baseline does not support the detected transition";break;}
                continue;
            }
            Double speed=motionSpeed(sensor,at);if(speed!=null&&speed>3)event.drivingSamples++;
            boolean corroborated=event.stationary&&(!"REFUEL".equals(event.eventType)||event.drivingSamples>=3);
            var verdict=FuelEventEvidence.next(event.beforeLiters,event.afterLiters,value,threshold,event.eventTime,event.lastSampleAt,event.stableSince,at,event.evidenceCount,event.coverageGap,corroborated);
            event.afterLiters=value;event.lastSampleAt=at;event.stableSince=verdict.stableSince();event.evidenceCount=verdict.count();event.coverageGap=verdict.gap();event.status=verdict.status();event.reason=verdict.reason();
            if("CONFIRMED".equals(event.status))settled=true;
            else if(!"PENDING".equals(event.status))break;
        }
        event.volumeLiters=Math.abs(event.afterLiters-event.beforeLiters);
        if("PENDING".equals(event.status)&&event.eventTime.isBefore(Instant.now().minusSeconds(1800))){event.status="UNCONFIRMED";event.reason="Evidence window ended without confirmation; manual review remains available";}
        events.saveAndFlush(event);alertLifecycle.synchronize(event);
        if("CONFIRMED".equals(event.status)&&!"CONFIRMED".equals(original))confirmedAlert(event);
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
        var policy=policies.forSensor(d);
        Double capacity=d.getTankCapacityLiters();
        Double changePercent=capacity==null||capacity<=0?null:event.volumeLiters/capacity*100;
        if(drain&&(!policy.drainEnabled()||changePercent==null||changePercent<policy.drainPercent()))return;
        alerts.fire(AlertEvent.builder().deviceId(d.getId()).imei(d.getImei()).orgId(event.organisationId)
            .alertType(drain?AlertType.FUEL_DRAINAGE:AlertType.FUEL_REFUEL).severity(drain?AlertSeverity.HIGH:AlertSeverity.LOW).alertTime(event.lastSampleAt)
            .fuelPercent(changePercent).fuelEventId(event.id)
            .message(String.format("Confirmed %s of %.1f L. Event %s",drain?"fuel loss; investigate the cause":"refuel",event.volumeLiters,event.id)).build());
    }
    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.licensing.DeviceLicenceGate licences;
}
