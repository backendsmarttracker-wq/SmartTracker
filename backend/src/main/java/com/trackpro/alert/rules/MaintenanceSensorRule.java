package com.trackpro.alert.rules;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.model.DeviceEntity;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Maintenance and external sensor alerts from odometer and raw device payloads.
 */
@Component
public class MaintenanceSensorRule implements AlertRule {

    private static final long SERVICE_INTERVAL_M = 10_000_000L;
    private static final Duration EVENT_COOLDOWN = Duration.ofMinutes(10);

    @Override
    public AlertType getType() {
        return AlertType.SERVICE_DUE;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        if (current == null) return List.of();

        List<AlertEvent> events = new ArrayList<>();
        String raw = normalize(current.rawPayload());

        if (isServiceDue(current, previous, raw) && canFire(device, AlertType.SERVICE_DUE, current, context)) {
            events.add(event(current, device, AlertType.SERVICE_DUE, AlertSeverity.MEDIUM,
                    "Odometer / service alert triggered"));
        }

        if (matches(raw, "temperature alert", "temp alert", "temperature high", "temperature low", "cold chain")
                && canFire(device, AlertType.TEMPERATURE_ALERT, current, context)) {
            events.add(event(current, device, AlertType.TEMPERATURE_ALERT, AlertSeverity.HIGH,
                    "Temperature threshold alert triggered"));
        }

        if (matches(raw, "weight alert", "load alert", "load change", "weight change", "cargo door", "cargo opened")
                && canFire(device, AlertType.WEIGHT_LOAD_CHANGE, current, context)) {
            events.add(event(current, device, AlertType.WEIGHT_LOAD_CHANGE, AlertSeverity.HIGH,
                    "Weight / load sensor alert triggered"));
        }

        return events;
    }

    private boolean isServiceDue(DeviceFrame current, DeviceFrame previous, String raw) {
        if (matches(raw, "service due", "maintenance due", "odometer service")) return true;
        if (current.odometerM() == null || current.odometerM() <= 0) return false;
        long previousOdometer = previous != null && previous.odometerM() != null ? previous.odometerM() : 0L;
        return previousOdometer / SERVICE_INTERVAL_M < current.odometerM() / SERVICE_INTERVAL_M;
    }

    private boolean canFire(DeviceEntity device, AlertType type, DeviceFrame current, AlertRuleContext context) {
        AlertRuleCache cache = context.cache();
        if (cache == null) return true;
        Instant now = alertTime(current);
        Optional<Instant> lastFired = cache.getLastAlertTime(device.getId(), type);
        if (lastFired.isPresent() && Duration.between(lastFired.get(), now).compareTo(EVENT_COOLDOWN) < 0) {
            return false;
        }
        cache.setLastAlertTime(device.getId(), type, now);
        return true;
    }

    private AlertEvent event(DeviceFrame current, DeviceEntity device, AlertType type, AlertSeverity severity, String message) {
        return AlertEvent.builder()
                .deviceId(device.getId())
                .imei(device.getImei())
                .orgId(device.getOrganisation() != null ? device.getOrganisation().getId() : null)
                .alertType(type)
                .severity(severity)
                .message(message)
                .alertTime(alertTime(current))
                .latitude(current.latitude())
                .longitude(current.longitude())
                .speedKph(current.speedKph())
                .odometerM(current.odometerM())
                .build();
    }

    private Instant alertTime(DeviceFrame current) {
        return current.eventTime() != null ? current.eventTime() : Instant.now();
    }

    private String normalize(String rawPayload) {
        return rawPayload == null ? "" : rawPayload.toLowerCase(Locale.ROOT);
    }

    private boolean matches(String raw, String... needles) {
        if (raw.isBlank()) return false;
        for (String needle : needles) {
            if (raw.contains(needle)) return true;
        }
        return false;
    }
}
