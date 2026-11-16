package com.trackpro.security;

import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.sms.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ManualActivationScopeTest {
    @Test void foreignDeviceIsRejectedBeforeActivationOrMutation() {
        var devices=mock(DeviceRepository.class);
        var activation=mock(DeviceActivationService.class);
        var scope=mock(TenantAccess.class);
        var device=new DeviceEntity();device.setId(UUID.randomUUID());
        device.setActivationStatus("ACTIVE");device.setActivationAttempts(2);
        when(devices.findByImei("test-device")).thenReturn(Optional.of(device));
        when(scope.device(device.getId())).thenThrow(new NotFoundException("Device not found"));
        var controller=new InboundSmsController(null,activation,devices,null,null,null,null,null,scope,null);
        assertThrows(NotFoundException.class,()->controller.triggerCheck("test-device"));
        assertEquals("ACTIVE",device.getActivationStatus());assertEquals(2,device.getActivationAttempts());
        verify(devices,never()).save(any());verifyNoInteractions(activation);
    }
    @Test void manualCheckStartsAFreshTimeoutWindowSoTheSchedulerCannotReDispatchImmediately(){
        var devices=mock(DeviceRepository.class);var activation=mock(DeviceActivationService.class);var scope=mock(TenantAccess.class);
        var device=new DeviceEntity();device.setId(UUID.randomUUID());device.setActivationStatus("UNREACHABLE");device.setActivationAttempts(3);
        device.setActivationAttemptedAt(java.time.Instant.now().minusSeconds(86400));
        when(devices.findByImei("test-device")).thenReturn(Optional.of(device));when(scope.device(device.getId())).thenReturn(device);
        var controller=new InboundSmsController(null,activation,devices,null,null,null,null,null,scope,null);
        var before=java.time.Instant.now();controller.triggerCheck("test-device");
        assertEquals("PENDING",device.getActivationStatus());assertEquals(0,device.getActivationAttempts());
        assertFalse(device.getActivationAttemptedAt().isBefore(before));verify(devices).save(device);verify(activation).initiateCheck(device);
    }
}
