package com.trackpro.alert.service;

import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.rules.AlertRule;
import com.trackpro.alert.rules.AlertRuleContext;
import com.trackpro.dto.telemetry.TelemetryEventDto;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Orchestrates all alert rules. Runs asynchronously on the telemetryExecutor
 * so alert evaluation never blocks the TCP/MQTT ingestion thread.
 */
@Component
public class AlertRuleEvaluator {

    private static final Logger log = LoggerFactory.getLogger(AlertRuleEvaluator.class);

    private final List<AlertRule> rules;
    private final AlertRuleContext context;
    private final AlertService alertService;
    private final TelemetryEventRepository telemetryRepository;
    @Nullable
    private final AlertRuleCache cache;

    @Autowired
    public AlertRuleEvaluator(List<AlertRule> rules,
                              AlertRuleContext context,
                              AlertService alertService,
                              TelemetryEventRepository telemetryRepository,
                              @Nullable AlertRuleCache cache) {
        this.rules = rules;
        this.context = context;
        this.alertService = alertService;
        this.telemetryRepository = telemetryRepository;
        this.cache = cache;
    }

    @Async("telemetryExecutor")
    public void evaluate(DeviceFrame payload,DeviceEntity device){
        try{evaluateCommitted(payload,device);}catch(RuntimeException failure){log.warn("Alert evaluation failed ({})",failure.getClass().getSimpleName());}
    }

    /** Called by the persisted worker inside one transaction; any failed rule retries the whole job. */
    public void evaluateCommitted(DeviceFrame payload,DeviceEntity device){
        DeviceFrame previous=loadPreviousFrame(device.getId(),payload);
        for(AlertRule rule:rules)for(AlertEvent event:rule.evaluate(payload,previous,device,context))alertService.fire(event);
        if(cache!=null){cache.setLastSeen(device.getId(),device.getLastCommunicationAt()==null?(payload.eventTime()==null?Instant.now():payload.eventTime()):device.getLastCommunicationAt());cache.setLastLocation(device.getId(),toDto(payload,device));}
    }

    /**
     * A record that arrived after a newer position: only its device alarms (SOS, power cut, tamper, towing, crash...)
     * are raised. Position-derived rules, the previous-frame lookup and the cached last location are left alone.
     */
    public void evaluateAlarmsCommitted(DeviceFrame payload,DeviceEntity device){
        for(AlertRule rule:rules)for(AlertEvent event:rule.evaluateLateAlarms(payload,device,context))alertService.fire(event);
    }

    private DeviceFrame loadPreviousFrame(UUID deviceId,DeviceFrame current){
        Instant at=current.eventTime()==null?Instant.now():current.eventTime();
        if(cache!=null){var cached=cache.getLastLocation(deviceId).map(this::toFrame).orElse(null);
            if(cached!=null&&cached.eventTime()!=null&&cached.eventTime().isBefore(at))return cached;}
        return telemetryRepository.findTopByDeviceIdAndEventTimeLessThanOrderByEventTimeDescReceivedAtDescIdDesc(deviceId,at).map(this::toFrame).orElse(null);
    }

    private DeviceFrame toFrame(TelemetryEventDto dto) {
        return DeviceFrame.builder()
                .eventTime(dto.eventTime())
                .latitude(dto.latitude())
                .longitude(dto.longitude())
                .speedKph(dto.speedKph())
                .headingDeg(dto.headingDeg())
                .satellites(dto.satellites())
                .ignition(dto.ignition())
                .voltageMv(dto.voltageMv())
                .gsmSignal(dto.gsmSignal())
                .odometerM(dto.odometerM())
                .build();
    }

    private DeviceFrame toFrame(TelemetryEvent event) {
        return DeviceFrame.builder()
                .eventTime(event.getEventTime())
                .latitude(event.getLatitude())
                .longitude(event.getLongitude())
                .altitudeM(event.getAltitudeM())
                .speedKph(event.getSpeedKph())
                .headingDeg(event.getHeadingDeg())
                .accuracyM(event.getAccuracyM())
                .satellites(event.getSatellites())
                .ignition(event.getIgnition())
                .voltageMv(event.getVoltageMv())
                .gsmSignal(event.getGsmSignal())
                .odometerM(event.getOdometerM())
                .rawPayload(event.getRawPayload())
                .build();
    }

    private TelemetryEventDto toDto(DeviceFrame frame, DeviceEntity device) {
        return new TelemetryEventDto(
                null, device.getId(), device.getImei(),
                frame.eventTime() != null ? frame.eventTime() : java.time.Instant.now(),
                java.time.Instant.now(),
                frame.latitude(), frame.longitude(), frame.altitudeM(),
                frame.speedKph(), frame.headingDeg(), frame.accuracyM(),
                frame.satellites(), frame.ignition(), frame.voltageMv(),
                frame.gsmSignal(), frame.odometerM()
        );
    }
}
