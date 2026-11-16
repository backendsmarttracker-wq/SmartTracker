package com.trackpro.controller;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.PlatformCapability;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.service.DeviceDirectoryService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Acknowledging an alert changes shared state, so read-only device scope is not enough. */
class AlertAcknowledgeScopeTest {
    final DeviceAlertRepository alerts=mock(DeviceAlertRepository.class);final UserRepository users=mock(UserRepository.class);
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);
    final TelemetryController controller=new TelemetryController(mock(TelemetryEventRepository.class),mock(FuelReadingRepository.class),alerts,mock(DeviceRepository.class),users,
            mock(com.trackpro.telemetry.TelemetryService.class),mock(com.trackpro.licensing.DeviceLicenceGate.class),directory);
    final UUID actor=UUID.randomUUID(),alertId=UUID.randomUUID(),deviceId=UUID.randomUUID();
    @BeforeEach void setup(){
        var principal=new TrackProUserPrincipal(actor,"viewer@example.test","",true,List.of("VIEWER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
        var device=new DeviceEntity();device.setId(deviceId);var alert=new DeviceAlert();alert.setDevice(device);
        when(alerts.findById(alertId)).thenReturn(Optional.of(alert));var user=new UserEntity();user.setId(actor);when(users.findById(actor)).thenReturn(Optional.of(user));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void acknowledgeRequiresDeviceWriteScope(){
        controller.acknowledgeAlert(alertId);
        verify(directory).require(deviceId,PlatformCapability.DEVICE_MANAGE);verify(directory,never()).require(deviceId,PlatformCapability.DEVICE_READ);
        verify(alerts).acknowledge(eq(alertId),any(),any());
    }
    @Test void readOnlyScopeCannotAcknowledge(){
        when(directory.require(deviceId,PlatformCapability.DEVICE_MANAGE)).thenThrow(new NotFoundException("Device not found"));
        assertThrows(NotFoundException.class,()->controller.acknowledgeAlert(alertId));verify(alerts,never()).acknowledge(any(),any(),any());
    }
}
