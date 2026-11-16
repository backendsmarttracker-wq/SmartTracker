package com.trackpro.alert.rules;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertType;
import com.trackpro.model.DeviceEntity;
import com.trackpro.telemetry.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class PowerHardwareRuleTest {
 PowerHardwareRule rule; DeviceEntity device; AlertRuleContext context;
 @BeforeEach void setup() { rule=new PowerHardwareRule(); device=new DeviceEntity(); device.setId(UUID.randomUUID()); device.setImei("test"); context=mock(AlertRuleContext.class); }
 @Test void lowSignalUsesOneToThreeSatellitesAndCooldown() {
  var now=Instant.now();
  var first=DeviceFrame.builder().eventTime(now).satellites(3).build();
  assertThat(rule.evaluate(first,null,device,context)).extracting(e->e.alertType()).containsExactly(AlertType.LOW_GPS_SIGNAL);
  assertThat(rule.evaluate(DeviceFrame.builder().eventTime(now.plusSeconds(10)).satellites(1).build(),first,device,context)).isEmpty();
  assertThat(rule.evaluate(DeviceFrame.builder().eventTime(now.plusSeconds(301)).satellites(2).build(),first,device,context)).extracting(e->e.alertType()).containsExactly(AlertType.LOW_GPS_SIGNAL);
 }
 @Test void healthyOrMissingSatellitesNeverCauseLowSignal() {
  assertThat(rule.evaluate(DeviceFrame.builder().satellites(8).build(),null,device,context)).isEmpty();
  assertThat(rule.evaluate(DeviceFrame.builder().build(),null,device,context)).isEmpty();
 }
 @Test void noFixIsLossRatherThanLowSignal() {
  assertThat(rule.evaluate(DeviceFrame.builder().satellites(2).gpsFix(false).build(),null,device,context)).extracting(e->e.alertType()).containsExactly(AlertType.GPS_SIGNAL_LOSS);
 }
 @Test void explicitPowerCutIsCriticalAndNotLowBattery() {
  var events=rule.evaluate(DeviceFrame.builder().powerCut(true).build(),null,device,context);
  assertThat(events).hasSize(1); assertThat(events.get(0).alertType()).isEqualTo(AlertType.POWER_CUT); assertThat(events.get(0).severity().name()).isEqualTo("CRITICAL");
 }
 @Test void falsePowerFlagCannotTriggerThroughRawText() throws Exception {
  var json=new ObjectMapper().readTree("{\"power_cut\":false,\"external_power_connected\":true}");
  assertThat(rule.evaluate(DeviceFrame.builder().powerCut(HardwareSignals.powerCut(json)).rawPayload(json.toString()).build(),null,device,context)).isEmpty();
 }
 @Test void onlyExplicitHardwareValuesAreParsed() throws Exception {
  var mapper=new ObjectMapper();
  assertThat(HardwareSignals.powerCut(mapper.readTree("{\"external_power_connected\":false}"))).isTrue();
  assertThat(HardwareSignals.powerCut(mapper.readTree("{\"alarm\":\"powerCut\"}"))).isTrue();
  assertThat(HardwareSignals.powerCut(mapper.readTree("{\"external_power_connected\":\"unknown\"}"))).isNull();
  assertThat(HardwareSignals.gpsFix(mapper.readTree("{\"gps_fix\":false}"))).isFalse();
 }
}
