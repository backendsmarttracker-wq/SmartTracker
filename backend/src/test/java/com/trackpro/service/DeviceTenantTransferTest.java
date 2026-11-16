package com.trackpro.service;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.licensing.LicenceGateway;
import com.trackpro.security.DeviceCommandPasswordCipher;
import com.trackpro.sms.DeviceActivationService;
import com.trackpro.exception.BadRequestException;
import com.trackpro.dto.admin.AdminDeviceUpdateRequest;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceTenantTransferTest {
    final DeviceRepository devices=mock(DeviceRepository.class);final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final LicenceGateway licences=mock(LicenceGateway.class);
    final AdminDeviceService service=new AdminDeviceService(devices,accounts,mock(UserRepository.class),mock(DeviceActivationService.class),mock(DeviceCommandPasswordCipher.class),licences,mock(FleetCapacity.class),mock(DeviceDataTransfer.class));
    OrganisationEntity account(UUID id){var row=new OrganisationEntity();row.setId(id);return row;}
    DeviceEntity device(UUID id,OrganisationEntity account){var row=new DeviceEntity();row.setId(id);row.setOrganisation(account);row.setVehiclePlate("TEST 001");row.setImei("990000000000001");var old=new UserEntity();old.setId(UUID.randomUUID());row.setOwner(old);row.getAssignedUsers().add(old);when(devices.findById(id)).thenReturn(Optional.of(row));when(devices.save(row)).thenReturn(row);return row;}
    @Test void transferReleasesSeatsAndClearsOldUsersOnVehicleAndAccessories(){
        var old=account(UUID.randomUUID());var target=account(UUID.randomUUID());var vehicle=device(UUID.randomUUID(),old);var camera=device(UUID.randomUUID(),old);camera.setGatewayDevice(vehicle);
        when(accounts.findById(target.getId())).thenReturn(Optional.of(target));when(devices.findByGatewayDeviceId(eq(vehicle.getId()),any())).thenReturn(List.of(camera));
        service.assignOrganisation(vehicle.getId(),target.getId());assertSame(target,vehicle.getOrganisation());assertSame(target,camera.getOrganisation());
        assertNull(vehicle.getOwner());assertNull(camera.getOwner());assertTrue(vehicle.getAssignedUsers().isEmpty());assertTrue(camera.getAssignedUsers().isEmpty());
        verify(licences).release(vehicle.getId());verify(licences).release(camera.getId());assertEquals("TEST 001",vehicle.getVehiclePlate());
    }
    @Test void returnToDefaultPreservesVehicleIdentityAndClearsOldAccess(){
        var vehicle=device(UUID.randomUUID(),account(UUID.randomUUID()));var platform=account(DefaultTenant.ID);when(accounts.findById(DefaultTenant.ID)).thenReturn(Optional.of(platform));
        service.unassign(vehicle.getId());assertSame(platform,vehicle.getOrganisation());assertEquals("TEST 001",vehicle.getVehiclePlate());assertNull(vehicle.getOwner());assertTrue(vehicle.getAssignedUsers().isEmpty());verify(licences).release(vehicle.getId());
    }
    @Test void attachedAccessoriesCannotMoveIndependentlyOrIntoSuspendedAccounts(){
        var source=account(UUID.randomUUID());var target=account(UUID.randomUUID());var vehicle=device(UUID.randomUUID(),source);var camera=device(UUID.randomUUID(),source);camera.setGatewayDevice(vehicle);
        when(accounts.findById(target.getId())).thenReturn(Optional.of(target));assertThrows(BadRequestException.class,()->service.assignOrganisation(camera.getId(),target.getId()));assertThrows(BadRequestException.class,()->service.unassign(camera.getId()));
        target.setStatus("Suspended");assertThrows(BadRequestException.class,()->service.assignOrganisation(vehicle.getId(),target.getId()));verifyNoInteractions(licences);
    }
    @Test void vehicleWithAttachedAccessoriesCannotBecomeAnAccessory(){
        var vehicle=device(UUID.randomUUID(),account(UUID.randomUUID()));vehicle.setDeviceType("Tracker");
        var accessory=new DeviceEntity();accessory.setGatewayDevice(vehicle);
        when(devices.findByGatewayDeviceId(eq(vehicle.getId()),any())).thenReturn(List.of(accessory));
        for(String type:List.of("Fuel sensor","Dashcam")){
            var request=new AdminDeviceUpdateRequest(
                    null,type,null,null,null,null,null,
                    null,null,null,null,null,null,null,
                    null,null,null,null,null,null,null);
            assertThrows(BadRequestException.class,()->service.update(vehicle.getId(),request));
            assertEquals("Tracker",vehicle.getDeviceType());
        }
        verify(devices,never()).save(vehicle);verifyNoInteractions(licences);
    }
}
