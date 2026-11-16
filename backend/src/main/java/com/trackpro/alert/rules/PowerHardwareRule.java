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
 * Detects tracker power, battery, GPS-fix, and antenna/tamper events.
 */
@Component
public class PowerHardwareRule implements AlertRule {

    private static final int LOW_EXTERNAL_BATTERY_MV = 11500;
    @org.springframework.beans.factory.annotation.Value("${trackpro.alerts.hardware.low-gps-satellites:3}")
    private int lowGpsSatellites = 3;
    private final java.util.concurrent.ConcurrentMap<String, Instant> localCooldowns = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Duration EVENT_COOLDOWN = Duration.ofMinutes(5);

    @Override
    public AlertType getType() {
        return AlertType.POWER_CUT;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        if (current == null) return List.of();

        List<AlertEvent> events = new ArrayList<>();
        String raw = normalize(current.rawPayload());

        if ((Boolean.TRUE.equals(current.powerCut()) || (current.powerCut() == null
                && !raw.stripLeading().startsWith("{")
                && matches(raw, "power cut", "main power cut", "external power disconnected", "power disconnected", "power_cut")))
                && canFire(device, AlertType.POWER_CUT, current, context)) {
            events.add(event(current, device, AlertType.POWER_CUT, AlertSeverity.CRITICAL,
                    "Main power cut: tracker disconnected from external battery"));
        }

        if (current.voltageMv() != null && current.voltageMv() > 0 && current.voltageMv() < LOW_EXTERNAL_BATTERY_MV
                && canFire(device, AlertType.LOW_EXTERNAL_BATTERY, current, context)) {
            events.add(event(current, device, AlertType.LOW_EXTERNAL_BATTERY, AlertSeverity.HIGH,
                    String.format("Low external battery: %.2f V", current.voltageMv() / 1000.0)));
        }

        if (matches(raw, "internal battery low", "backup battery low", "device battery low", "low internal battery", "low backup battery")
                && canFire(device, AlertType.LOW_INTERNAL_BATTERY, current, context)) {
            events.add(event(current, device, AlertType.LOW_INTERNAL_BATTERY, AlertSeverity.HIGH,
                    "Low internal backup battery"));
        }

        boolean gpsLost = isGpsSignalLost(current, previous, raw);
        if (gpsLost && canFire(device, AlertType.GPS_SIGNAL_LOSS, current, context)) {
            events.add(event(current, device, AlertType.GPS_SIGNAL_LOSS, AlertSeverity.MEDIUM,
                    "GPS signal loss / blind spot detected"));
        }

        if (!gpsLost && current.satellites() != null && current.satellites() > 0
                && current.satellites() <= lowGpsSatellites
                && canFire(device, AlertType.LOW_GPS_SIGNAL, current, context)) {
            events.add(event(current, device, AlertType.LOW_GPS_SIGNAL, AlertSeverity.MEDIUM,
                    "Low GPS signal: only " + current.satellites() + " satellites visible"));
        }

        if (matches(raw, "antenna cut", "gps antenna", "gsm antenna", "antenna unplug", "antenna disconnected", "antenna damaged")
                && canFire(device, AlertType.ANTENNA_CUT, current, context)) {
            events.add(event(current, device, AlertType.ANTENNA_CUT, AlertSeverity.HIGH,
                    "Antenna cut / tamper alert triggered"));
        }

        return events;
    }

    private boolean isGpsSignalLost(DeviceFrame current, DeviceFrame previous, String raw) {
        if (Boolean.FALSE.equals(current.gpsFix())) return true;
        if (!raw.stripLeading().startsWith("{") && matches(raw, "gps lost", "gps signal loss", "no gps", "gps no fix", "blind spot", "jammer", "jamming")) return true;
        return current.satellites() != null && current.satellites() == 0;
    }

    private boolean canFire(DeviceEntity device, AlertType type, DeviceFrame current, AlertRuleContext context) {
        AlertRuleCache cache = context.cache();
        if (cache == null) {
            Instant now = alertTime(current);
            var allowed = new java.util.concurrent.atomic.AtomicBoolean(false);
            localCooldowns.compute(device.getId() + ":" + type, (key, last) -> {
                if (last == null || Duration.between(last, now).compareTo(EVENT_COOLDOWN) >= 0) { allowed.set(true); return now; }
                return last;
            });
            return allowed.get();
        }
        Instant now = alertTime(current);
        Optional<Instant> lastFired = cache.getLastAlertTime(device.getId(), type);
        if (lastFired.isPresent() && Duration.between(lastFired.get(), now).compareTo(EVENT_COOLDOWN) < 0) {
            return false;
        }
        cache.setLastAlertTime(device.getId(), type, now);
        return true;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 300000)
    public void expireLocalCooldowns() {
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(10));
        localCooldowns.entrySet().removeIf(entry -> entry.getValue().isBefore(cutoff));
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
