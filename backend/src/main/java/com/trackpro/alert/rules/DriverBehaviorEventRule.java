package com.trackpro.alert.rules;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.model.DeviceEntity;
import com.trackpro.telemetry.DeviceAlarm;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Detects driver behavior events that are not covered by speed-only rules.
 */
@Component
public class DriverBehaviorEventRule implements AlertRule {

    private static final double MIN_CORNERING_SPEED_KMH = 25.0;
    private static final double HARSH_TURN_DEGREES = 55.0;
    private static final double MAX_TURN_SECONDS = 4.0;
    private static final Duration EVENT_COOLDOWN = Duration.ofMinutes(2);

    @Override
    public AlertType getType() {
        return AlertType.HARSH_CORNERING;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        if (current == null) return List.of();

        List<AlertEvent> events = new ArrayList<>();
        if (isHarshCornering(current, previous) && canFire(device, AlertType.HARSH_CORNERING, current, context)) {
            events.add(event(current, device, AlertType.HARSH_CORNERING, AlertSeverity.MEDIUM,
                    "Harsh cornering detected"));
        }

        // Crash comes only from the typed alarm the tracker protocol decoded; raw payload text is never matched.
        if (current.hasAlarm(DeviceAlarm.CRASH) && canFire(device, AlertType.CRASH, current, context)) {
            events.add(event(current, device, AlertType.CRASH, AlertSeverity.CRITICAL,
                    "Crash / impact alert triggered"));
        }

        return events;
    }

    /** A crash reported by a late record still raises one alert; harsh cornering needs live order and is skipped. */
    @Override
    public List<AlertEvent> evaluateLateAlarms(DeviceFrame current, DeviceEntity device, AlertRuleContext context) {
        if (current == null || !current.hasAlarm(DeviceAlarm.CRASH) || !canFire(device, AlertType.CRASH, current, context)) return List.of();
        return List.of(event(current, device, AlertType.CRASH, AlertSeverity.CRITICAL, "Crash / impact alert triggered (delayed tracker record)"));
    }

    private boolean isHarshCornering(DeviceFrame current, DeviceFrame previous) {
        if (previous == null || current.headingDeg() == null || previous.headingDeg() == null) return false;
        double speed = current.speedKph() != null ? current.speedKph() : 0.0;
        if (speed < MIN_CORNERING_SPEED_KMH) return false;
        if (current.eventTime() == null || previous.eventTime() == null) return false;

        double seconds = Duration.between(previous.eventTime(), current.eventTime()).toMillis() / 1000.0;
        if (seconds <= 0 || seconds > MAX_TURN_SECONDS) return false;

        return headingDelta(current.headingDeg(), previous.headingDeg()) >= HARSH_TURN_DEGREES;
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

    private double headingDelta(double a, double b) {
        double diff = Math.abs(a - b) % 360.0;
        return diff > 180.0 ? 360.0 - diff : diff;
    }
}
