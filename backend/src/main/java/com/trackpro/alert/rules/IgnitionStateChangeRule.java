package com.trackpro.alert.rules;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Emits a user-facing alert whenever the tracker reports an ignition state change.
 */
@Component
public class IgnitionStateChangeRule implements AlertRule {

    private static final List<AlertType> IGNITION_TYPES = List.of(AlertType.IGNITION_ON, AlertType.IGNITION_OFF);

    private final DeviceAlertRepository alertRepository;

    public IgnitionStateChangeRule(DeviceAlertRepository alertRepository) {
        this.alertRepository = alertRepository;
    }

    @Override
    public AlertType getType() {
        return AlertType.IGNITION_ON;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        if (current == null || current.ignition() == null) {
            return Collections.emptyList();
        }
        Boolean previousIgnition = previous != null ? previous.ignition() : null;
        if (previousIgnition != null && current.ignition().equals(previousIgnition)) {
            if (!alertRepository.existsByDeviceIdAndAlertTypeIn(device.getId(), IGNITION_TYPES)) {
                return buildEvent(current, device);
            }
            return Collections.emptyList();
        }
        // The last alerted state decides whether this is a change: records between ignition reports can carry no
        // ignition (GT06 location records while driving), and a heartbeat stamped by the server can arrive just before
        // a position stamped earlier by the tracker's clock, so the "previous" record alone repeats ON/OFF alerts.
        var last = alertRepository.findFirstByDeviceIdAndAlertTypeInOrderByAlertTimeDesc(device.getId(), IGNITION_TYPES);
        if (last.isPresent() && (last.get().getAlertType() == AlertType.IGNITION_ON) == current.ignition()) {
            return Collections.emptyList();
        }

        return buildEvent(current, device);
    }

    private List<AlertEvent> buildEvent(DeviceFrame current, DeviceEntity device) {
        boolean ignitionOn = current.ignition();
        Instant alertTime = current.eventTime() != null ? current.eventTime() : Instant.now();
        return List.of(AlertEvent.builder()
                .deviceId(device.getId())
                .imei(device.getImei())
                .orgId(device.getOrganisation() != null ? device.getOrganisation().getId() : null)
                .alertType(ignitionOn ? AlertType.IGNITION_ON : AlertType.IGNITION_OFF)
                .severity(AlertSeverity.LOW)
                .message(ignitionOn ? "Ignition turned ON" : "Ignition turned OFF")
                .alertTime(alertTime)
                .latitude(current.latitude())
                .longitude(current.longitude())
                .speedKph(current.speedKph())
                .odometerM(current.odometerM())
                .build());
    }
}
