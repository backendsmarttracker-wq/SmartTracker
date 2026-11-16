package com.trackpro.mettax;

import com.trackpro.repository.*;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.service.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class MettaRelaySafetyTest {
  @Test void relayNeedsFreshValidGpsAndZeroSpeedEvenWhenAnOldReportWasJustReceived() {
    var repository=mock(TelemetryEventRepository.class);var latest=mock(TelemetryEvent.class);UUID id=UUID.randomUUID();when(repository.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(id)).thenReturn(Optional.of(latest));when(latest.getLatitude()).thenReturn(6.5);when(latest.getLongitude()).thenReturn(3.3);when(latest.getSatellites()).thenReturn(9);when(latest.getSpeedKph()).thenReturn(0.0);when(latest.getReceivedAt()).thenReturn(Instant.now());when(latest.getEventTime()).thenReturn(Instant.now());when(latest.getRawPayload()).thenReturn("{\"source\":\"mettax\",\"statusFlags\":2,\"deviceTimeKnown\":true}");
    var service=new DashcamService(mock(DeviceRepository.class),mock(DashcamEventRepository.class),mock(UserRepository.class),mock(TraccarDashcamClient.class),repository,mock(com.trackpro.security.TenantAccess.class),mock(com.trackpro.licensing.DeviceLicenceGate.class));
    assertThatCode(()->service.requireStationaryForRelay(id)).doesNotThrowAnyException();
    when(latest.getRawPayload()).thenReturn("{\"source\":\"mettax\",\"statusFlags\":0,\"deviceTimeKnown\":true}");assertThatThrownBy(()->service.requireStationaryForRelay(id)).isInstanceOf(com.trackpro.exception.BadRequestException.class);
    when(latest.getRawPayload()).thenReturn("{\"source\":\"mettax\",\"statusFlags\":2,\"deviceTimeKnown\":true}");when(latest.getEventTime()).thenReturn(Instant.now().minusSeconds(3600));assertThatThrownBy(()->service.requireStationaryForRelay(id)).isInstanceOf(com.trackpro.exception.BadRequestException.class);
    when(latest.getEventTime()).thenReturn(Instant.now());when(latest.getSpeedKph()).thenReturn(Double.NaN);assertThatThrownBy(()->service.requireStationaryForRelay(id)).isInstanceOf(com.trackpro.exception.BadRequestException.class);
  }
}
