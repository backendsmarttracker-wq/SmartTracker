package com.trackpro.service;

import com.trackpro.geocode.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TrackingReportLocationTest {
    @Test void heartbeatsKeepConnectivityCurrentWithoutErasingTheLastKnownAddress(){
        var scope=mock(FleetReadScope.class);var telemetry=mock(TelemetryEventRepository.class);
        var geocode=mock(ReverseGeocodeService.class);var device=new DeviceEntity();device.setId(UUID.randomUUID());device.setName("Vehicle");
        var now=Instant.now();var heartbeat=new TelemetryEvent();heartbeat.setDevice(device);heartbeat.setReceivedAt(now);
        var fix=new TelemetryEvent();fix.setDevice(device);fix.setLatitude(6.5);fix.setLongitude(3.3);fix.setEventTime(now.minusSeconds(3600));
        when(scope.devices(null,"control","vehicles")).thenReturn(List.of(device));
        when(telemetry.findLatestReportsForDevices(List.of(device.getId()))).thenReturn(List.of(heartbeat));
        when(telemetry.findLatestForDevices(List.of(device.getId()))).thenReturn(List.of(fix));
        when(geocode.reverse(6.5,3.3)).thenReturn(Optional.of(new ReverseGeocodeService.Result("Lagos, Nigeria",6.5,3.3)));
        var service=new TrackingReportService(scope,null,null,null,telemetry,null,null,null,null,null);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"locations",new ReportLocationService(geocode));
        var row=service.rows("status",now.minusSeconds(86400),now,null).get(0);
        assertEquals("ONLINE",row.get("status"));assertEquals(now,row.get("time"));
        assertEquals("Lagos, Nigeria",row.get("location"));assertEquals(fix.getEventTime(),row.get("positionTime"));
    }
}
