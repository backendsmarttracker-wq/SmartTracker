package com.trackpro.alert.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trackpro.alert.AlertType;
import com.trackpro.model.DeviceAlert;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IgnitionStateChangeRuleTest {

    private final DeviceAlertRepository alerts = mock(DeviceAlertRepository.class);
    private final IgnitionStateChangeRule rule = new IgnitionStateChangeRule(alerts);
    private final DeviceEntity device = device();

    @Test
    void anUnknownGapDoesNotRepeatTheLastAlertedState() {
        lastAlert(AlertType.IGNITION_OFF);
        assertThat(rule.evaluate(frame(false), frame(null), device, mock(AlertRuleContext.class))).isEmpty();
    }

    @Test
    void anUnknownGapFollowedByARealChangeStillAlerts() {
        lastAlert(AlertType.IGNITION_OFF);
        var events = rule.evaluate(frame(true), frame(null), device, mock(AlertRuleContext.class));
        assertThat(events).singleElement().satisfies(event -> assertThat(event.alertType()).isEqualTo(AlertType.IGNITION_ON));
    }

    @Test
    void aPositionStampedBeforeTheHeartbeatDoesNotRepeatTheAlert() {
        lastAlert(AlertType.IGNITION_OFF);
        assertThat(rule.evaluate(frame(false), frame(true), device, mock(AlertRuleContext.class))).isEmpty();
    }

    @Test
    void aKnownChangeAlerts() {
        var events = rule.evaluate(frame(false), frame(true), device, mock(AlertRuleContext.class));
        assertThat(events).singleElement().satisfies(event -> assertThat(event.alertType()).isEqualTo(AlertType.IGNITION_OFF));
    }

    private void lastAlert(AlertType type) {
        DeviceAlert alert = new DeviceAlert();
        alert.setAlertType(type);
        when(alerts.findFirstByDeviceIdAndAlertTypeInOrderByAlertTimeDesc(eq(device.getId()), any())).thenReturn(Optional.of(alert));
    }

    private static DeviceFrame frame(Boolean ignition) {
        return DeviceFrame.builder().eventTime(Instant.now()).ignition(ignition).speedKph(0.0).build();
    }

    private static DeviceEntity device() {
        DeviceEntity d = new DeviceEntity();
        d.setId(UUID.randomUUID());
        d.setImei("123456789012345");
        return d;
    }
}
