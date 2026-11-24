package com.trackpro.alert.rules;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.model.DeviceEntity;
import com.trackpro.telemetry.DeviceAlarm;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Tracker power, battery, GPS-fix, jamming and antenna events, driven only by typed decoder fields (never by text
 * found in the raw payload).
 *
 * <p>Power cut and low batteries are conditions the tracker repeats on every report while they last. They fire on
 * the transition into the condition and re-arm on the way out: POWER_CUT once when external power goes away,
 * POWER_RESTORED once when it returns; low external battery re-arms only after the voltage recovers
 * {@link #LOW_EXTERNAL_BATTERY_HYSTERESIS_MV} above the threshold.
 */
@Component
public class PowerHardwareRule implements AlertRule {

    /** Fallback low external battery threshold; a per-account rule may supply its own via {@link #lowExternalBatteryThresholdMv}. */
    static final int LOW_EXTERNAL_BATTERY_MV = 11500;
    static final int LOW_EXTERNAL_BATTERY_HYSTERESIS_MV = 500;
    /** Below this the reading is a disconnected or absent supply, not a weak vehicle battery. */
    static final int MIN_SUPPLY_MV = 5000;
    private static final Duration EVENT_COOLDOWN = Duration.ofMinutes(5);
    private static final Duration LOW_INTERNAL_COOLDOWN = Duration.ofHours(6);
    private static final Duration ALARM_EPISODE_GAP = Duration.ofMinutes(10);
    /** A latched condition is rewritten at least this often so its 48 h state expiry never re-arms it while it lasts. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(2);
    private static final Duration LATCH_REFRESH = Duration.ofHours(12);
    static final String POWER = "power", LOW_EXTERNAL = "lowExternalBattery", LOW_INTERNAL = "lowInternalBattery";
    static final String CUT = "CUT", PRESENT = "PRESENT", LOW = "LOW", OK = "OK";

    @org.springframework.beans.factory.annotation.Value("${trackpro.alerts.hardware.low-gps-satellites:3}")
    private int lowGpsSatellites = 3;
    private final DeviceAlarmState state = new DeviceAlarmState();

    @Override
    public AlertType getType() {
        return AlertType.POWER_CUT;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        if (current == null) return List.of();
        List<AlertEvent> events = new ArrayList<>();
        Instant at = alertTime(current);

        Boolean cut = current.powerCut();
        if (cut == null && current.hasAlarm(DeviceAlarm.POWER_CUT)) cut = true;
        if (cut == null && current.hasAlarm(DeviceAlarm.POWER_RESTORED)) cut = false;
        if (cut != null) {
            String transition = transition(device, POWER, cut ? CUT : PRESENT, CUT, at, context);
            if (CUT.equals(transition) && state.cooldownElapsed(device, AlertType.POWER_CUT, at, EVENT_COOLDOWN, context)) {
                events.add(event(current, device, AlertType.POWER_CUT, AlertSeverity.CRITICAL,
                        "Main power cut: tracker disconnected from external battery"));
            } else if (PRESENT.equals(transition) && state.cooldownElapsed(device, AlertType.POWER_RESTORED, at, EVENT_COOLDOWN, context)) {
                events.add(event(current, device, AlertType.POWER_RESTORED, AlertSeverity.LOW,
                        "Main power restored: tracker reconnected to external battery"));
            }
        }

        Integer mv = current.voltageMv();
        if (mv != null && mv >= MIN_SUPPLY_MV && !Boolean.TRUE.equals(cut)) {
            int threshold = lowExternalBatteryThresholdMv(device, context);
            String reading = mv < threshold ? LOW : mv >= threshold + LOW_EXTERNAL_BATTERY_HYSTERESIS_MV ? OK : null;
            if (reading != null && LOW.equals(transition(device, LOW_EXTERNAL, reading, LOW, at, context))
                    && state.cooldownElapsed(device, AlertType.LOW_EXTERNAL_BATTERY, at, EVENT_COOLDOWN, context)) {
                events.add(event(current, device, AlertType.LOW_EXTERNAL_BATTERY, AlertSeverity.HIGH,
                        String.format("Low external battery: %.2f V", mv / 1000.0)));
            }
        }

        Boolean lowInternal = current.lowInternalBattery();
        if (lowInternal == null && current.hasAlarm(DeviceAlarm.LOW_BATTERY)) lowInternal = true;
        if (lowInternal != null && LOW.equals(transition(device, LOW_INTERNAL, lowInternal ? LOW : OK, LOW, at, context))
                && state.cooldownElapsed(device, AlertType.LOW_INTERNAL_BATTERY, at, LOW_INTERNAL_COOLDOWN, context)) {
            events.add(event(current, device, AlertType.LOW_INTERNAL_BATTERY, AlertSeverity.HIGH,
                    "Low internal backup battery"));
        }

        boolean gpsLost = Boolean.FALSE.equals(current.gpsFix()) || (current.satellites() != null && current.satellites() == 0);
        if (gpsLost && state.cooldownElapsed(device, AlertType.GPS_SIGNAL_LOSS, at, EVENT_COOLDOWN, context)) {
            events.add(event(current, device, AlertType.GPS_SIGNAL_LOSS, AlertSeverity.MEDIUM,
                    "GPS signal loss / blind spot detected"));
        }
        if (!gpsLost && current.satellites() != null && current.satellites() > 0
                && current.satellites() <= lowGpsSatellites
                && state.cooldownElapsed(device, AlertType.LOW_GPS_SIGNAL, at, EVENT_COOLDOWN, context)) {
            events.add(event(current, device, AlertType.LOW_GPS_SIGNAL, AlertSeverity.MEDIUM,
                    "Low GPS signal: only " + current.satellites() + " satellites visible"));
        }

        events.addAll(heldAlarms(current, device, context, at));
        return events;
    }

    /** Late record: its power-cut alarm still raises one alert unless the cut is already latched; no state changes. */
    @Override
    public List<AlertEvent> evaluateLateAlarms(DeviceFrame current, DeviceEntity device, AlertRuleContext context) {
        if (current == null) return List.of();
        Instant at = alertTime(current);
        List<AlertEvent> events = new ArrayList<>();
        if (current.hasAlarm(DeviceAlarm.POWER_CUT)
                && !state.latch(device, POWER, context).map(latch -> CUT.equals(latch.value())).orElse(false)
                && state.newEpisode(device, DeviceAlarm.POWER_CUT.name(), at, ALARM_EPISODE_GAP, context)) {
            events.add(event(current, device, AlertType.POWER_CUT, AlertSeverity.CRITICAL,
                    "Main power cut reported by a delayed tracker record"));
        }
        events.addAll(heldAlarms(current, device, context, at));
        return events;
    }

    /** Jamming and antenna-cut alarms repeat while they last; one alert per episode. */
    private List<AlertEvent> heldAlarms(DeviceFrame current, DeviceEntity device, AlertRuleContext context, Instant at) {
        List<AlertEvent> events = new ArrayList<>();
        if (current.hasAlarm(DeviceAlarm.JAMMING)
                && state.newEpisode(device, DeviceAlarm.JAMMING.name(), at, ALARM_EPISODE_GAP, context)) {
            events.add(event(current, device, AlertType.GPS_JAMMING, AlertSeverity.HIGH,
                    "GPS/GSM jamming detected"));
        }
        if (current.hasAlarm(DeviceAlarm.ANTENNA_CUT)
                && state.newEpisode(device, DeviceAlarm.ANTENNA_CUT.name(), at, ALARM_EPISODE_GAP, context)) {
            events.add(event(current, device, AlertType.ANTENNA_CUT, AlertSeverity.HIGH,
                    "Antenna cut / tamper alert triggered"));
        }
        return events;
    }

    /**
     * Low external battery threshold in mV for this tracker. Hook for rule-driven thresholds; the fallback is
     * {@value #LOW_EXTERNAL_BATTERY_MV} mV.
     */
    protected int lowExternalBatteryThresholdMv(DeviceEntity device, AlertRuleContext context) {
        if (context == null) return LOW_EXTERNAL_BATTERY_MV;
        var volts = context.threshold(device, com.trackpro.alert.AlertType.LOW_EXTERNAL_BATTERY, "voltage");
        return volts.isPresent() ? (int) Math.round(volts.getAsDouble() * 1000) : LOW_EXTERNAL_BATTERY_MV;
    }

    /**
     * Records the latest reading of a latched condition. Returns the new value when the reading changed it from a
     * known different value — or entered {@code alarmValue} from no known state — and null otherwise. Readings older
     * than the latched one are ignored.
     */
    private String transition(DeviceEntity device, String name, String reading, String alarmValue, Instant at, AlertRuleContext context) {
        var latched = state.latch(device, name, context).orElse(null);
        if (latched != null && at.isBefore(latched.at().minus(CLOCK_SKEW))) return null;
        if (latched == null) {
            state.setLatch(device, name, reading, at, context);
            return reading.equals(alarmValue) ? reading : null;
        }
        if (latched.value().equals(reading)) {
            if (Duration.between(latched.at(), at).compareTo(LATCH_REFRESH) >= 0) state.setLatch(device, name, reading, at, context);
            return null;
        }
        state.setLatch(device, name, reading, at, context);
        return reading;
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
}
