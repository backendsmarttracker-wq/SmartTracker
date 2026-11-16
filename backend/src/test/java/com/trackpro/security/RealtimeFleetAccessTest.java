package com.trackpro.security;

import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RealtimeFleetAccessTest {
    final UUID actor=UUID.randomUUID(),account=UUID.randomUUID(),deviceId=UUID.randomUUID();
    final AccountScopeResolver scopes=mock(AccountScopeResolver.class);final DeviceRepository devices=mock(DeviceRepository.class);final TripRepository trips=mock(TripRepository.class);final DeviceLicenceGate gate=mock(DeviceLicenceGate.class);
    final RealtimeFleetAccess service=new RealtimeFleetAccess(scopes,devices,trips,gate);
    @Test void foreignObjectIsRejectedBeforeEntitlementLookup(){
        when(scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,account,false,false,Set.of(account)));
        assertFalse(service.device(actor,deviceId,"control"));verifyNoInteractions(gate);
    }
    @Test void queuedPriorAccountFramesCannotReachNewAccountEvenWithCurrentLicence(){
        var boundary=java.time.Instant.now();var device=new DeviceEntity();device.setDataVisibleFrom(boundary);
        when(scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,account,false,false,Set.of(account)));
        when(devices.findScopedDirectoryRows(List.of(deviceId),false,false,actor,Set.of(account))).thenReturn(List.of(device));
        when(gate.permits(deviceId,"control")).thenReturn(true);
        assertFalse(service.deviceEvent(actor,deviceId,"control",boundary.minusSeconds(1)));
        assertFalse(service.deviceEvent(actor,deviceId,"control",null));
        assertTrue(service.deviceEvent(actor,deviceId,"control",boundary));
        assertTrue(service.deviceEvent(actor,deviceId,"control",boundary.plusSeconds(1)));
    }
    @Test void rootStillNeedsCurrentLicenceAndRevocationStopsSubsequentFrames(){
        when(scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,null,true,false,Set.of()));
        when(devices.findScopedDirectoryRows(anyCollection(),eq(true),eq(false),eq(actor),anyCollection())).thenReturn(List.of(new DeviceEntity()));
        when(gate.permits(deviceId,"control")).thenReturn(true,false);
        assertTrue(service.device(actor,deviceId,"control"));assertFalse(service.device(actor,deviceId,"control"));
    }
    @Test void descendantObjectsUseCanonicalTreeAndModuleSpecificEntitlement(){
        UUID child=UUID.randomUUID();when(scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,account,false,false,Set.of(account,child)));
        when(devices.findScopedDirectoryRows(List.of(deviceId),false,false,actor,Set.of(account,child))).thenReturn(List.of(new DeviceEntity()));
        when(gate.permits(deviceId,"fuel")).thenReturn(true);assertTrue(service.device(actor,deviceId,"fuel"));assertFalse(service.device(actor,deviceId,"video"));
    }
    @Test void driverScoresBindAccountDriverTripObjectAndVideoLicence(){
        var organisation=new OrganisationEntity();organisation.setId(account);var driver=new UserEntity();driver.setId(UUID.randomUUID());driver.setOrganisation(organisation);var device=new DeviceEntity();device.setId(deviceId);device.setOrganisation(organisation);
        var trip=new TripEntity();trip.setId(UUID.randomUUID());trip.setDriver(driver);trip.setDevice(device);
        when(scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,account,false,false,Set.of(account)));
        when(trips.findById(trip.getId())).thenReturn(Optional.of(trip));when(devices.findScopedDirectoryRows(List.of(deviceId),false,false,actor,Set.of(account))).thenReturn(List.of(device));
        assertFalse(service.driverScore(actor,account,driver.getId(),trip.getId()));when(gate.permits(deviceId,"video")).thenReturn(true);
        assertTrue(service.driverScore(actor,account,driver.getId(),trip.getId()));assertFalse(service.driverScore(actor,account,UUID.randomUUID(),trip.getId()));assertFalse(service.driverScore(actor,UUID.randomUUID(),driver.getId(),trip.getId()));
    }
}
