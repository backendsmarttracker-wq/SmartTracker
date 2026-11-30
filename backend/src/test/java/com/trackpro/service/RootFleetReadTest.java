package com.trackpro.service;

import com.trackpro.controller.PlaybackController;
import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RootFleetReadTest {
    final DeviceRepository devices=mock(DeviceRepository.class);
    final UserRepository users=mock(UserRepository.class);
    final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);
    final DeviceService service=new DeviceService(devices,users,new DefaultTenant(mock(OrganisationRepository.class)),directory,mock(com.trackpro.licensing.LicenceGateway.class),mock(FleetCapacity.class));
    final UUID userId=UUID.randomUUID(),deviceId=UUID.randomUUID(),orgId=UUID.randomUUID();
    @BeforeEach void prepare(){var user=new UserEntity();user.setId(userId);when(users.findById(userId)).thenReturn(Optional.of(user));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void login(String role){var principal=new TrackProUserPrincipal(userId,"qa@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    DeviceEntity vehicle(){var device=new DeviceEntity();device.setId(deviceId);device.setImei("123456789012345");device.setVehiclePlate("SMK 589 LA");return device;}
    @Test void rootInventoryAndSearchUseGlobalQueryWithNarrowing(){
        login("SUPER_ADMIN");var pageable=PageRequest.of(0,25);when(directory.page(pageable,"",null)).thenReturn(new PageImpl<>(List.of(DeviceService.toDto(vehicle()))));
        assertEquals(1,service.listMine(pageable).getTotalElements());when(directory.page(pageable,"SMK",List.of(orgId))).thenReturn(new PageImpl<>(List.of(DeviceService.toDto(vehicle()))));
        when(directory.page(pageable,"SMK",List.of())).thenReturn(Page.empty(pageable));
        assertEquals(1,service.searchMine(pageable,"SMK",List.of(orgId)).getTotalElements());assertTrue(service.searchMine(pageable,"SMK",List.of()).isEmpty());
        verify(devices,never()).findByOwnerId(any(),any());verify(devices,never()).searchAccessible(any(),any(),anyString(),anyBoolean(),anyList(),any());
    }
    @Test void rootDetailAndReplayCanOpenForeignFleetVehicle(){
        login("SUPER_ADMIN");when(devices.findById(deviceId)).thenReturn(Optional.of(vehicle()));when(directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ)).thenReturn(vehicle());assertEquals(deviceId,service.getMine(deviceId).id());
        var from=Instant.parse("2026-11-01T00:00:00Z");when(telemetry.findPlaybackSamples(eq(deviceId),eq(from),eq(from.plusSeconds(3600)),any())).thenReturn(List.of());
        when(directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ)).thenReturn(vehicle());var replay=new PlaybackController(directory,telemetry,mock(com.trackpro.licensing.DeviceLicenceGate.class),mock(com.trackpro.repository.DeviceAlertRepository.class));assertEquals(deviceId,replay.playback(deviceId,from,from.plusSeconds(3600),100,null).deviceId());
        assertThrows(BadRequestException.class,()->replay.playback(deviceId,from,from.plusSeconds(31L*86400+1),100,null));
    }
    @Test void ordinaryUserStillCannotReadForeignVehicle(){
        login("ADMIN");when(directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ)).thenThrow(new NotFoundException("Device not found"));assertThrows(NotFoundException.class,()->service.getMine(deviceId));verify(devices,never()).findById(any());
    }
    @Test void registrationWithoutLicenceDoesNotPersistDevice(){
        login("ADMIN");
        assertThrows(BadRequestException.class,()->service.createMine(new com.trackpro.dto.device.DeviceCreateRequest("123456789012345","Vehicle",null,null,null,null,null,null)));
        verify(devices,never()).save(any());
    }
    @Test void newlyRegisteredDeviceInheritsOwnersTenant(){
        login("ADMIN");var org=new OrganisationEntity();org.setId(orgId);var owner=new UserEntity();owner.setId(userId);owner.setOrganisation(org);when(users.findById(userId)).thenReturn(Optional.of(owner));when(devices.save(any())).thenAnswer(invocation->{DeviceEntity device=invocation.getArgument(0);device.setId(deviceId);return device;});
        var created=service.createMine(new com.trackpro.dto.device.DeviceCreateRequest("123456789012345","Tenant vehicle",null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,UUID.randomUUID()));assertEquals(orgId,created.organisationId());verify(devices).save(argThat(device->device.getOwner()==owner&&device.getOrganisation()==org));
    }
    @Test void licensedModelStaysOnStandardIntakeUntilGatewayIsChosen(){ // gateway enrolment happens only from Fuel Hub
        login("ADMIN");var organisation=new OrganisationEntity();organisation.setId(orgId);var owner=new UserEntity();owner.setId(userId);owner.setOrganisation(organisation);
        when(users.findById(userId)).thenReturn(Optional.of(owner));
        when(devices.save(any())).thenAnswer(invocation->{DeviceEntity device=invocation.getArgument(0);device.setId(deviceId);return device;});
        var gateway=mock(com.trackpro.gateway.TrackingGatewayService.class);
        @SuppressWarnings("unchecked") org.springframework.beans.factory.ObjectProvider<com.trackpro.gateway.TrackingGatewayService> provider=mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);lenient().when(gateway.supportsNewDevice(any())).thenReturn(true);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"trackingGateway",provider);
        var request=new com.trackpro.dto.device.DeviceCreateRequest("123456789012345","Vehicle","GPS Tracker",null,null,null,"ABC 123",null,"teltonika","FMB130",null,null,null,null,null,null,null,UUID.randomUUID());
        assertEquals("FMB130",service.createMine(request).model());
        verify(gateway,never()).connect(any(),any());
        verify(devices).flush();
        var queclink=new com.trackpro.dto.device.DeviceCreateRequest("123456789012346","Van","GPS Tracker",null,null,null,"ABC 124",null,"gl200","GV300",null,null,null,null,null,null,null,UUID.randomUUID());
        service.createMine(queclink);
        verify(gateway).connect(deviceId,new com.trackpro.gateway.TrackingGatewayService.Connection(true,"gl200"));
    }
}
