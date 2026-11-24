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
 * Security alerts: movement with the ignition off, and SOS, tamper, towing, door and shock alarms decoded by the
 * tracker protocol. Alarms come only from typed decoder fields, never from text found in the raw payload.
 */
@Component
public class SecurityTheftRule implements AlertRule {

    private static final double MOVING_SPEED_KMH = 5.0;
    private static final double MOVEMENT_DISTANCE_M = 30.0;
    private static final Duration EVENT_COOLDOWN = Duration.ofMinutes(2);
    private static final Duration ALARM_EPISODE_GAP = Duration.ofMinutes(10);
    private final DeviceAlarmState state = new DeviceAlarmState();

    @Override
    public AlertType getType() {
        return AlertType.UNEXPECTED_MOVEMENT;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        if (current == null) return List.of();

        List<AlertEvent> events = new ArrayList<>();
        if (isTowMovement(current, previous) && canFire(device, AlertType.UNEXPECTED_MOVEMENT, current, context)) {
            events.add(event(current, device, AlertType.UNEXPECTED_MOVEMENT, AlertSeverity.HIGH,
                    "Vehicle movement detected while ignition is OFF"));
        }

        events.addAll(alarms(current, device, context, false));
        return events;
    }

    /** Late record: its SOS, tamper, towing and door alarms still raise one alert each; movement is not inferred. */
    @Override
    public List<AlertEvent> evaluateLateAlarms(DeviceFrame current, DeviceEntity device, AlertRuleContext context) {
        return current == null ? List.of() : alarms(current, device, context, true);
    }

    /**
     * Typed alarms decoded from the tracker protocol. Trackers repeat held alarms on every report while they last,
     * so each alarm raises one alert per episode (not seen within {@link #ALARM_EPISODE_GAP}).
     */
    private List<AlertEvent> alarms(DeviceFrame current, DeviceEntity device, AlertRuleContext context, boolean late) {
        List<AlertEvent> events = new ArrayList<>();
        var reported = current.alarms();
        if (reported.isEmpty()) return events;
        Instant at = alertTime(current);
        for (var alarm : ALARMS) {
            if (!reported.contains(alarm.alarm()) || (late && !alarm.alarm().incident())) continue;
            if (!state.newEpisode(device, alarm.alarm().name(), at, ALARM_EPISODE_GAP, context)) continue;
            events.add(event(current, device, alarm.type(), alarm.severity(), late ? alarm.message() + " (delayed tracker record)" : alarm.message()));
        }
        return events;
    }

    private record AlarmAlert(DeviceAlarm alarm, AlertType type, AlertSeverity severity, String message) {}
    private static final List<AlarmAlert> ALARMS = List.of(
            new AlarmAlert(DeviceAlarm.SOS, AlertType.SOS, AlertSeverity.CRITICAL, "SOS / panic button alert triggered"),
            new AlarmAlert(DeviceAlarm.TAMPER, AlertType.DEVICE_TAMPER, AlertSeverity.HIGH, "Tracker tamper / removal detected"),
            new AlarmAlert(DeviceAlarm.TOWING, AlertType.TOWING, AlertSeverity.HIGH, "Towing detected: vehicle moved with ignition off"),
            new AlarmAlert(DeviceAlarm.DOOR, AlertType.DOOR_OPEN, AlertSeverity.HIGH, "Door open / intrusion alert triggered"),
            new AlarmAlert(DeviceAlarm.SHOCK, AlertType.VIBRATION_SHOCK, AlertSeverity.MEDIUM, "Vibration / shock detected"));

    private boolean isTowMovement(DeviceFrame current, DeviceFrame previous) {
        if (!Boolean.FALSE.equals(current.ignition())) return false;
        if (current.speedKph() != null && current.speedKph() > MOVING_SPEED_KMH) return true;
        if (previous == null || !Boolean.FALSE.equals(previous.ignition())) return false;
        if (current.latitude() == null || current.longitude() == null || previous.latitude() == null || previous.longitude() == null) {
            return false;
        }
        return distanceMeters(previous.latitude(), previous.longitude(), current.latitude(), current.longitude()) >= MOVEMENT_DISTANCE_M;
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

    private double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double earthRadiusM = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return earthRadiusM * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
