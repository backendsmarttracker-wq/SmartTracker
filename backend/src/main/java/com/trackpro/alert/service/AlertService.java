package com.trackpro.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.config.TelemetryProperties;
import com.trackpro.dto.telemetry.DeviceAlertDto;
import com.trackpro.model.DeviceAlert;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.GeofenceEntity;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.scorecard.DriverScoreService;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.eclipse.paho.client.mqttv3.IMqttClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertService {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.trackpro.service.DeviceAccountLinks accountLinks;

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private final DeviceAlertRepository alertRepository;
    private final DeviceRepository deviceRepository;
    private final SimpMessagingTemplate ws;
    private final TelemetryProperties props;
    private final ObjectMapper objectMapper;
    private final Optional<IMqttClient> mqttClient;
    private final DriverScoreService driverScoreService;
    @Autowired
    private com.trackpro.service.OperationalAlertPolicyService alertPolicies;
    @Autowired private AlertEmailOutbox emailOutbox;
    /** Optional so hand-built services in tests keep the historical "every alert fires" behaviour. */
    @Autowired(required = false) private AlertRuleConfig ruleConfig;
    @Autowired(required = false) private AlertRuleStateStore ruleState;
    @Autowired(required = false) private com.trackpro.licensing.DeviceLicenceGate fuelLicences;
    @Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<com.trackpro.video.VideoPanicEvidence> panicEvidence;

    @Autowired
    public AlertService(
            DeviceAlertRepository alertRepository,
            DeviceRepository deviceRepository,
            SimpMessagingTemplate ws,
            TelemetryProperties props,
            ObjectMapper objectMapper,
            Optional<IMqttClient> mqttClient,
            DriverScoreService driverScoreService
    ) {
        this.alertRepository = alertRepository;
        this.deviceRepository = deviceRepository;
        this.ws = ws;
        this.props = props;
        this.objectMapper = objectMapper;
        this.mqttClient = mqttClient;
        this.driverScoreService = driverScoreService;
    }

    @Transactional
    public boolean fire(AlertEvent event) {
        DeviceEntity device = deviceRepository.findById(event.deviceId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown device: " + event.deviceId()));
        if(event.alertType()==com.trackpro.alert.AlertType.SOS&&!"dashcam".equalsIgnoreCase(device.getDeviceType())&&panicEvidence!=null&&panicEvidence.getIfAvailable()!=null&&event.alertTime()!=null&&event.alertTime().isAfter(java.time.Instant.now().minusSeconds(900))&&event.alertTime().isBefore(java.time.Instant.now().plusSeconds(120))&&device.getOrganisation()!=null)panicEvidence.getObject().admitVehicle(device.getId(),device.getOrganisation().getId(),event.alertTime());
        if("fuel".equals(AlertPreferenceKey.module(event.alertType()))&&fuelLicences!=null&&!fuelLicences.permits(device.getId(),"fuel"))return false;
        if("video".equals(AlertPreferenceKey.module(event.alertType()))&&fuelLicences!=null&&!fuelLicences.permits(device.getId(),"video"))return false;
        if(event.fuelEventId()!=null&&alertRepository.existsByFuelEventId(event.fuelEventId()))return false;
        if("dashcam".equalsIgnoreCase(device.getDeviceType())&&alertPolicies!=null){
            var policy=alertPolicies.video(device);
            if(!policy.enabled()||event.severity().ordinal()<policy.minimumSeverity().ordinal())return false;
        }

        // Account rules gate generation: no enabled matching rule, no alert. Devices without an account keep firing.
        java.util.List<AlertRuleConfig.Rule> matched = java.util.List.of();
        boolean gated = ruleConfig != null && device.getOrganisation() != null;
        if (gated) {
            matched = ruleConfig.matching(device, event);
            if (matched.isEmpty()) return false;
        }

        // For overspeed during debounce: update the open alert's duration instead of creating a new one
        if (event.alertType() == com.trackpro.alert.AlertType.OVERSPEED) {
            Optional<DeviceAlert> openAlert = alertRepository
                    .findTop2ByDeviceIdAndAlertTypeAndAcknowledgedFalseOrderByAlertTimeDesc(device.getId(), event.alertType())
                    .stream().findFirst();
            if (openAlert.isPresent()) {
                DeviceAlert alert = openAlert.get();
                long seconds = Duration.between(alert.getAlertTime(), event.alertTime()).getSeconds();
                alert.setDurationSeconds(Math.max(0, seconds));
                alertRepository.save(alert);
                broadcast(alert);
                return true;
            }
        }

        if (gated) {
            matched = outsideCooldown(matched, device, event);
            if (matched.isEmpty()) return false;
        }

        DeviceAlert alert = toEntity(event, device);
        if (!matched.isEmpty()) { alert.setAlertRuleId(matched.get(0).id()); alert.setAlertRuleName(matched.get(0).name()); }
        alertRepository.save(alert);
        if(emailOutbox!=null){alertRepository.flush();emailOutbox.enqueue(alert);
            for (var rule : matched) if (rule.notifyEmail() && !rule.emails().isEmpty()) emailOutbox.enqueueRuleRecipients(alert, rule.id(), rule.emails());}
        log.info("Alert fired type={} device={} imei={}", event.alertType(), device.getId(), device.getImei());
        if (!gated || matched.stream().anyMatch(AlertRuleConfig.Rule::notifyWeb)) broadcast(alert);
        else publishToMqtt(device.getId(), toDto(alert));

        if (driverScoreService.isDrivingBehaviour(event.alertType())) {
            driverScoreService.activeTripForDevice(device.getId()).ifPresent(tripId ->
                    driverScoreService.recordEvent(tripId, event.alertType(), event.severity(),
                            event.relatedGeofenceId() != null));
        }

        return true;
    }

    /** Per-rule cooldown keyed by (rule, device[, zone/place]); durable with the alert transaction. */
    private java.util.List<AlertRuleConfig.Rule> outsideCooldown(java.util.List<AlertRuleConfig.Rule> rules, DeviceEntity device, AlertEvent event) {
        if (ruleState == null) return rules;
        java.time.Instant at = event.alertTime() == null ? java.time.Instant.now() : event.alertTime();
        UUID scope = event.relatedGeofenceId() != null ? event.relatedGeofenceId() : event.relatedPlaceId();
        var eligible = new java.util.ArrayList<AlertRuleConfig.Rule>();
        for (var rule : rules) {
            if (rule.cooldownMinutes() <= 0) { eligible.add(rule); continue; }
            String key = "rule:" + device.getId() + ":" + rule.id() + (scope == null ? "" : ":" + scope);
            String last = ruleState.get(key);
            if (last != null) {
                try { if (at.isBefore(java.time.Instant.parse(last).plus(Duration.ofMinutes(rule.cooldownMinutes())))) continue; }
                catch (java.time.format.DateTimeParseException ignored) {}
            }
            ruleState.put(key, at.toString(), Duration.ofMinutes(rule.cooldownMinutes()).plusMinutes(1));
            eligible.add(rule);
        }
        return eligible;
    }

    private void broadcast(DeviceAlert alert) {
        DeviceAlertDto dto = toDto(alert);
        java.util.UUID deviceId=alert.getDevice().getId();
        com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/devices/" + deviceId + "/alerts", dto));
        com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/alerts", dto));
        java.util.UUID account=alert.getDevice().getOrganisation()==null?null:alert.getDevice().getOrganisation().getId();
        if(account!=null)com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/accounts/" + account + "/alerts", dto));
        if(accountLinks!=null)for(java.util.UUID linked:accountLinks.accounts(deviceId))if(!linked.equals(account))com.trackpro.service.CommittedEffects.run(()->ws.convertAndSend("/topic/accounts/" + linked + "/alerts", dto));
        publishToMqtt(alert.getDevice().getId(), dto);
    }

    @Autowired private com.trackpro.telemetry.MqttOutboundPublisher outboundPublisher;

    private void publishToMqtt(UUID deviceId, DeviceAlertDto dto) {
        if (props.mqtt().enabled() && mqttClient.isPresent()) outboundPublisher.publish(deviceId, "alert", dto);
    }


    private DeviceAlert toEntity(AlertEvent event, DeviceEntity device) {
        DeviceAlert alert = new DeviceAlert();
        alert.setDevice(device);
        alert.setAlertTime(event.alertTime());
        alert.setAlertType(event.alertType());
        alert.setSeverity(event.severity());
        alert.setMessage(event.message());
        alert.setFuelEventId(event.fuelEventId());
        alert.setLatitude(event.latitude());
        alert.setLongitude(event.longitude());
        alert.setSpeedKph(event.speedKph());
        alert.setDurationSeconds(event.durationSeconds());
        if (event.relatedGeofenceId() != null) {
            GeofenceEntity geofence = new GeofenceEntity();
            geofence.setId(event.relatedGeofenceId());
            alert.setRelatedGeofence(geofence);
        }
        return alert;
    }

    private DeviceAlertDto toDto(DeviceAlert a) {
        return new DeviceAlertDto(
                a.getId(), a.getDevice().getId(), a.getAlertTime(), a.getReceivedAt(),
                a.getAlertType(), a.getSeverity(), a.getMessage(),
                a.isAcknowledged(), a.getAckAt(), a.getLatitude(), a.getLongitude(),
                a.getSpeedKph(), a.getDurationSeconds(),
                a.getRelatedGeofence() != null ? a.getRelatedGeofence().getId() : null,
                a.getRelatedGeofence() != null ? a.getRelatedGeofence().getName() : null
        );
    }
}
