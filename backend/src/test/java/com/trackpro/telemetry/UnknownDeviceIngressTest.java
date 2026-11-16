package com.trackpro.telemetry;

import com.trackpro.repository.*;
import com.trackpro.security.DeviceQuarantine;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UnknownDeviceIngressTest {
    @Test void unknownTelemetryCannotCreateFleetRecordsOrBroadcastPositions(){
        var devices=mock(DeviceRepository.class);var telemetry=mock(TelemetryEventRepository.class);var fuel=mock(FuelReadingRepository.class);var ws=mock(SimpMessagingTemplate.class);var pending=mock(DeviceQuarantine.class);
        var service=new TelemetryService(devices,telemetry,fuel,ws,null,null,Optional.empty(),Optional.empty(),null,null,Optional.empty(),null,null);
        ReflectionTestUtils.setField(service,"quarantine",pending);
        String imei="123456789012345";when(devices.findByImei(imei)).thenReturn(Optional.empty());
        assertNull(service.ingestTelemetry(DeviceFrame.builder().imei(imei).latitude(6.5).longitude(3.4).build()));
        verify(pending).observe(imei);verify(devices,never()).save(any());verifyNoInteractions(telemetry,fuel,ws);
    }
}
