package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.service.AlertService;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.telemetry.TelemetryService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MettaReportBehaviorTest {
  @Test void commissionedRecorderCannotFallBackToTheLegacyControlOrAttachmentIdentity(){
    UUID id=UUID.randomUUID();var devices=mock(DeviceRepository.class);var camera=mock(DeviceEntity.class);when(camera.getId()).thenReturn(id);when(camera.getSerialNo()).thenReturn("999000123456");when(devices.findByDeviceTypeIgnoreCase("Dashcam")).thenReturn(List.of(camera));
    var service=new MettaReportService(devices,mock(DashcamEventRepository.class),mock(TelemetryService.class),new ObjectMapper(),mock(MettaCommandService.class),mock(AlertService.class),mock(MettaFiles.class),"UTC");
    assertThat(service.resolve("999000123456")).isEqualTo(id);var directory=mock(org.springframework.jdbc.core.JdbcTemplate.class);when(directory.queryForObject(anyString(),eq(Integer.class),eq(id))).thenReturn(1);org.springframework.test.util.ReflectionTestUtils.setField(service,"recorderDirectory",directory);
    assertThatThrownBy(()->service.resolve("999000123456")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("native control");
  }
  private static byte[] point(byte[] extra, int kind) {
    return new Writer()
        .u32(0)
        .u32(2)
        .u32(6_500_000)
        .u32(3_300_000)
        .u16(20)
        .u16(0)
        .u16(0)
        .bytes(time("2026-11-04T12:30:00"))
        .u8(kind)
        .u8(extra.length)
        .bytes(extra)
        .array();
  }

  private static byte[] alert(int state, int type) {
    return new Writer()
        .u32(100)
        .u8(state)
        .u8(type)
        .u8(1)
        .bytes(new byte[5])
        .u8(0)
        .u16(20)
        .u32(6_500_000)
        .u32(3_300_000)
        .bytes(time("2026-11-04T12:30:00"))
        .u16(0)
        .bytes(new byte[16])
        .array();
  }

  @Test
  void snapshotsAndEndedWarningsDoNotCreateFalseSafetyAlertsButRemainInTheTimeline() {
    UUID id = UUID.randomUUID();
    var devices = mock(DeviceRepository.class);
    var events = mock(DashcamEventRepository.class);
    var telemetry = mock(TelemetryService.class);
    var alerts = mock(AlertService.class);
    var camera = mock(DeviceEntity.class);
    when(camera.getId()).thenReturn(id);
    when(camera.getImei()).thenReturn("868628072025645");
    when(devices.findById(id)).thenReturn(Optional.of(camera));
    when(devices.getReferenceById(id)).thenReturn(camera);
    var service =
        new MettaReportService(
            devices,
            events,
            telemetry,
            new ObjectMapper(),
            mock(MettaCommandService.class),
            alerts,
            mock(MettaFiles.class),
            "UTC");
    service.accept(id, new Message(0x0200, "105045133913", 1, -1, 1, 1, point(alert(0, 17), 0x64)));
    service.accept(id, new Message(0x0200, "105045133913", 2, -1, 1, 1, point(alert(2, 8), 0x65)));
    verify(alerts, never()).fire(any());
    var saved = ArgumentCaptor.forClass(DashcamEvent.class);
    verify(events, times(2)).save(saved.capture());
    assertThat(saved.getAllValues())
        .extracting(DashcamEvent::getEventType)
        .containsExactly("ACTIVE_SNAPSHOT", "SEAT_BELT_END");
    service.accept(id, new Message(0x0200, "105045133913", 3, -1, 1, 1, point(alert(1, 8), 0x65)));
    verify(alerts, times(1)).fire(any());
  }

  @Test
  void unknownOrTruncatedOptionalFieldsDoNotEraseValidGps() {
    byte[] extra = new Writer().u8(0xff).u8(99).u8(1).array();
    byte[] body =
        new Writer()
            .u32(0)
            .u32(2)
            .u32(6_500_000)
            .u32(3_300_000)
            .u16(20)
            .u16(0)
            .u16(0)
            .bytes(time("2026-11-04T12:30:00"))
            .bytes(extra)
            .array();
    assertThat(MettaReports.location(body))
        .containsEntry("latitude", 6.5)
        .containsEntry("unparsedOptionalHex", "ff6301");
  }
  @Test void rolledBackAlarmDoesNotPoisonTheRetryDeduplicationCache(){
    UUID id=UUID.randomUUID();var devices=mock(DeviceRepository.class);var events=mock(DashcamEventRepository.class);var alerts=mock(AlertService.class);var camera=mock(DeviceEntity.class);when(camera.getId()).thenReturn(id);when(camera.getImei()).thenReturn("999000123456789");when(devices.findById(id)).thenReturn(Optional.of(camera));when(devices.getReferenceById(id)).thenReturn(camera);
    var service=new MettaReportService(devices,events,mock(TelemetryService.class),new ObjectMapper(),mock(MettaCommandService.class),alerts,mock(MettaFiles.class),"UTC");when(alerts.fire(any())).thenThrow(new IllegalStateException("transaction failed")).thenReturn(true);var message=new Message(0x0200,"999000123456",1,-1,1,1,point(alert(1,8),0x65));
    org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
    try{assertThatThrownBy(()->service.accept(id,message)).isInstanceOf(IllegalStateException.class);for(var callback:org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations())callback.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);}
    finally{org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();}
    service.accept(id,message);verify(alerts,times(2)).fire(any());verify(events,times(2)).save(any());
  }
}
