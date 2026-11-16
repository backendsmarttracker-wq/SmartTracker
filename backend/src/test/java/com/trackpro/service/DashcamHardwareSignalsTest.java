package com.trackpro.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.telemetry.DeviceFrame;
import com.trackpro.telemetry.TelemetryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DashcamHardwareSignalsTest {
    @Test void processesNewHardwareReportEvenWhenGpsFixTimeIsUnchanged() throws Exception {
        var devices = mock(DeviceRepository.class);
        var traccar = mock(TraccarDashcamClient.class);
        var telemetry = mock(TelemetryService.class);
        var device = new DeviceEntity(); device.setImei("868628072025645"); device.setName("Camera"); device.setSerialNo("628072025645");
        when(devices.findByDeviceTypeIgnoreCase("Dashcam")).thenReturn(List.of(device));
        when(traccar.enabled()).thenReturn(true);
        when(traccar.ensureDevice(anyString(), anyString(), nullable(String.class))).thenReturn(1L);
        var mapper = new ObjectMapper();
        when(traccar.latestPositions(1L)).thenReturn(
            mapper.readTree("[{\"fixTime\":\"2026-11-04T10:00:00Z\",\"deviceTime\":\"2026-11-04T10:01:00Z\",\"valid\":true,\"attributes\":{\"sat\":9}}]"),
            mapper.readTree("[{\"fixTime\":\"2026-11-04T10:00:00Z\",\"deviceTime\":\"2026-11-04T10:02:00Z\",\"valid\":false,\"attributes\":{\"alarm\":\"powerCut\",\"sat\":0}}]")
        );
        var sync = new DashcamTelemetrySync(devices, traccar, telemetry); sync.sync(); sync.sync();
        var frames = ArgumentCaptor.forClass(DeviceFrame.class);
        verify(telemetry, times(2)).ingestTelemetry(frames.capture());
        assertThat(frames.getAllValues().get(1).powerCut()).isTrue();
        assertThat(frames.getAllValues().get(1).gpsFix()).isFalse();
    }
}
