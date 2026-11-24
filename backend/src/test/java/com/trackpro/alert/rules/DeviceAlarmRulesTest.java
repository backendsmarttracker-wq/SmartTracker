package com.trackpro.alert.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertPreferenceKey;
import com.trackpro.model.DeviceEntity;
import com.trackpro.telemetry.DeviceAlarm;
import com.trackpro.telemetry.DeviceFrame;
import com.trackpro.telemetry.HardwareSignals;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Typed alarms drive the power, security and crash rules; held conditions fire on transitions only. */
class DeviceAlarmRulesTest {
    PowerHardwareRule power;
    SecurityTheftRule security;
    DriverBehaviorEventRule behaviour;
    DeviceEntity device;
    AlertRuleContext context;
    Instant t0 = Instant.parse("2026-11-04T08:00:00Z");

    @BeforeEach
    void setup() {
        power = new PowerHardwareRule();
        security = new SecurityTheftRule();
        behaviour = new DriverBehaviorEventRule();
        device = new DeviceEntity();
        device.setId(UUID.randomUUID());
        device.setImei("357445101467641");
        context = mock(AlertRuleContext.class);
    }

    private List<AlertType> power(DeviceFrame frame) {
        return power.evaluate(frame, null, device, context).stream().map(AlertEvent::alertType).toList();
    }

    private DeviceFrame heartbeat(int minutes, Boolean cut) {
        return DeviceFrame.builder().eventTime(t0.plusSeconds(minutes * 60L)).powerCut(cut).build();
    }

    @Test
    void powerCutFiresOnceAndRestoreFiresOnce() {
        assertThat(power(heartbeat(0, false))).as("first known state: present, nothing to report").isEmpty();
        assertThat(power(heartbeat(3, true))).containsExactly(AlertType.POWER_CUT);
        for (int minute = 6; minute <= 60; minute += 3) assertThat(power(heartbeat(minute, true))).as("still cut at %d", minute).isEmpty();
        assertThat(power(heartbeat(63, false))).containsExactly(AlertType.POWER_RESTORED);
        assertThat(power(heartbeat(66, false))).isEmpty();
        assertThat(power(heartbeat(90, true))).as("a new cut after the restore").containsExactly(AlertType.POWER_CUT);
    }

    @Test
    void unknownPowerStateNeitherCutsNorRestores() {
        assertThat(power(heartbeat(0, true))).containsExactly(AlertType.POWER_CUT);
        assertThat(power(heartbeat(3, null))).isEmpty();
        assertThat(power(heartbeat(6, true))).isEmpty();
    }

    @Test
    void alarmPacketAndFollowingHeartbeatsRaiseOnePowerCut() {
        assertThat(power(heartbeat(0, false))).isEmpty();
        var alarm = DeviceFrame.builder().eventTime(t0.plusSeconds(100)).powerCut(true).alarm(DeviceAlarm.POWER_CUT).latitude(6.5).longitude(3.3).build();
        assertThat(power(alarm)).containsExactly(AlertType.POWER_CUT);
        assertThat(power(heartbeat(4, true))).isEmpty();
        assertThat(power.evaluateLateAlarms(alarm, device, context)).as("a late copy while the cut is latched").isEmpty();
    }

    @Test
    void lowExternalBatteryUsesHysteresis() {
        var volts = new int[]{12400, 11400, 11300, 11600, 11900, 11400, 12100, 11200};
        var fired = new java.util.ArrayList<Boolean>();
        for (int i = 0; i < volts.length; i++)
            fired.add(power(DeviceFrame.builder().eventTime(t0.plusSeconds(600L * i)).voltageMv(volts[i]).build()).contains(AlertType.LOW_EXTERNAL_BATTERY));
        // 11.4 V fires; 11.6/11.9 V stay below the 12.0 V re-arm level; 12.1 V re-arms; 11.2 V fires again.
        assertThat(fired).containsExactly(false, true, false, false, false, false, false, true);
    }

    @Test
    void lowExternalBatteryIgnoresDisconnectedSupply() {
        assertThat(power(DeviceFrame.builder().eventTime(t0).voltageMv(300).build())).isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0).voltageMv(9000).powerCut(true).build())).containsExactly(AlertType.POWER_CUT);
    }

    @Test
    void lowInternalBatteryFiresOnTransition() {
        assertThat(power(DeviceFrame.builder().eventTime(t0).lowInternalBattery(true).build())).containsExactly(AlertType.LOW_INTERNAL_BATTERY);
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(180)).lowInternalBattery(true).build())).isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(360)).lowInternalBattery(false).build())).isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(540)).lowInternalBattery(true).build())).as("re-armed but inside the 6 h cooldown").isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(7 * 3600)).lowInternalBattery(false).build())).isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(7 * 3600 + 60)).lowInternalBattery(true).build())).containsExactly(AlertType.LOW_INTERNAL_BATTERY);
    }

    @Test
    void jammingRaisesGpsJammingOncePerEpisode() {
        assertThat(power(DeviceFrame.builder().eventTime(t0).alarm(DeviceAlarm.JAMMING).build())).containsExactly(AlertType.GPS_JAMMING);
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(60)).alarm(DeviceAlarm.JAMMING).build())).isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0.plusSeconds(3600)).alarm(DeviceAlarm.JAMMING).build())).containsExactly(AlertType.GPS_JAMMING);
    }

    @Test
    void securityAlarmsComeFromTypedFieldsOnly() throws Exception {
        var sos = DeviceFrame.builder().eventTime(t0).alarm(DeviceAlarm.SOS).build();
        var events = security.evaluate(sos, null, device, context);
        assertThat(events).extracting(AlertEvent::alertType).containsExactly(AlertType.SOS);
        assertThat(events.get(0).severity().name()).isEqualTo("CRITICAL");
        assertThat(security.evaluate(DeviceFrame.builder().eventTime(t0.plusSeconds(30)).alarm(DeviceAlarm.SOS).build(), null, device, context))
                .as("held SOS repeated on the next report").isEmpty();
        assertThat(security.evaluate(DeviceFrame.builder().eventTime(t0).alarm("TAMPER,TOWING").build(), null, device, context))
                .extracting(AlertEvent::alertType).containsExactly(AlertType.DEVICE_TAMPER, AlertType.TOWING);

        var json = new ObjectMapper().readTree("{\"sos\":false,\"panic\":\"none\",\"tamper\":false,\"door_open\":false,\"vibration\":0}");
        var jsonFrame = DeviceFrame.builder().eventTime(t0).alarm(HardwareSignals.alarm(json)).rawPayload(json.toString()).build();
        assertThat(security.evaluate(jsonFrame, null, device, context)).isEmpty();
        assertThat(behaviour.evaluate(DeviceFrame.builder().eventTime(t0).rawPayload("{\"crash\":false}").build(), null, device, context)).isEmpty();
        assertThat(power(DeviceFrame.builder().eventTime(t0).rawPayload("{\"power_cut\":0,\"jamming\":false}").build())).isEmpty();
        assertThat(HardwareSignals.alarm(new ObjectMapper().readTree("{\"alarm\":[\"sos\",\"tow\"]}"))).isEqualTo("SOS,TOWING");
    }

    @Test
    void lateRecordsRaiseIncidentAlarmsButNoPositionOrShockAlerts() {
        var late = DeviceFrame.builder().eventTime(t0).alarm("SOS,SHOCK").ignition(false).speedKph(40.0).build();
        assertThat(security.evaluateLateAlarms(late, device, context)).extracting(AlertEvent::alertType).containsExactly(AlertType.SOS);
        assertThat(new OverspeedRuleProbe().lateAlerts(late, device, context)).isEmpty();
        var crash = DeviceFrame.builder().eventTime(t0).alarm(DeviceAlarm.CRASH).build();
        assertThat(behaviour.evaluateLateAlarms(crash, device, context)).extracting(AlertEvent::alertType).containsExactly(AlertType.CRASH);
        assertThat(behaviour.evaluate(crash, null, device, context)).extracting(AlertEvent::alertType).containsExactly(AlertType.CRASH);
    }

    @Test
    void newTypesMapToExistingPreferenceKeys() {
        assertThat(AlertPreferenceKey.of(AlertType.DEVICE_TAMPER)).isEqualTo("deviceDisassemble");
        assertThat(AlertPreferenceKey.of(AlertType.TOWING)).isEqualTo("unexpectedMovement");
        assertThat(AlertPreferenceKey.of(AlertType.GPS_JAMMING)).isEqualTo("gpsSignalLoss");
        assertThat(AlertPreferenceKey.of(AlertType.POWER_RESTORED)).isEqualTo("powerCut");
    }

    /** Any rule that does not override the late-alarm hook raises nothing for a late record. */
    private static final class OverspeedRuleProbe implements AlertRule {
        @Override public AlertType getType() { return AlertType.OVERSPEED; }
        @Override public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
            throw new AssertionError("position rules must not run for late records");
        }
        List<AlertEvent> lateAlerts(DeviceFrame frame, DeviceEntity device, AlertRuleContext context) { return evaluateLateAlarms(frame, device, context); }
    }
}
