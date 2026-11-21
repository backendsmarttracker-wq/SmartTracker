package com.trackpro.controller;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.*;
import com.trackpro.security.PlatformCapability;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.telemetry.TelemetryService;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiveTrackingBoundaryTest {
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);
    final DeviceLicenceGate gate=mock(DeviceLicenceGate.class);
    final DeviceRepository devices=mock(DeviceRepository.class);
    final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    final FuelReadingRepository fuel=mock(FuelReadingRepository.class);
    final LiveTrackingController controller=new LiveTrackingController(devices,telemetry,mock(DeviceAlertRepository.class),mock(GeofenceRepository.class),fuel,mock(UserRepository.class),mock(TelemetryService.class),directory,gate);
    DeviceDto dto(UUID id){return new DeviceDto(id,"990000000000001","Fixture","GPS",null,"TEST",null,Instant.now(),null,null,null,null,null,null,null,null,null,null,null,null,null);}
    @Test void cursorSurvivesUnlicensedPageWithoutLeakingTelemetry(){
        UUID id=UUID.randomUUID();var asOf=Instant.now();
        when(directory.cursor(null,100,"",List.of(),"vehicles")).thenReturn(new DeviceDirectoryService.CursorPage(List.of(dto(id)),"next",true,asOf));
        when(gate.permitted(List.of(id),"control")).thenReturn(Set.of());
        when(directory.selectedRows(List.of(),List.of())).thenReturn(List.of());
        var page=controller.objectsPage(null,100,"",List.of(),null);
        assertTrue(page.content().isEmpty());assertEquals("next",page.nextCursor());assertTrue(page.hasMore());assertEquals(asOf,page.asOf());
        verifyNoInteractions(telemetry,fuel,devices);
    }
    @Test void basicLocationDoesNotReadFuelOrCameraData(){
        UUID id=UUID.randomUUID();DeviceEntity device=new DeviceEntity();device.setId(id);device.setDeviceType("GPS");
        when(directory.cursor(null,100,"",null,"vehicles")).thenReturn(new DeviceDirectoryService.CursorPage(List.of(dto(id)),null,false,Instant.now()));
        when(gate.permitted(List.of(id),"control")).thenReturn(Set.of(id));
        when(directory.selectedRows(List.of(id),null)).thenReturn(List.of(device));
        var page=controller.objectsPage(null,100,"",null,null);
        assertEquals(1,page.content().size());assertNull(page.content().get(0).latestFuel());assertNull(page.content().get(0).dashcam());
        verifyNoInteractions(fuel,devices);verify(telemetry).findLatestReportsForDevices(List.of(id));
    }
    @Test void deepLinkCannotEscapeSelectedAccount(){
        UUID id=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
        when(directory.cursor(null,100,"",List.of(own),"vehicles")).thenReturn(new DeviceDirectoryService.CursorPage(List.of(),null,false,Instant.now()));
        var organisation=new OrganisationEntity();organisation.setId(foreign);var device=new DeviceEntity();device.setId(id);device.setOrganisation(organisation);
        when(directory.require(id,PlatformCapability.DEVICE_READ)).thenReturn(device);
        assertThrows(com.trackpro.exception.NotFoundException.class,()->controller.objectsPage(null,100,"",List.of(own),id));
        verifyNoInteractions(telemetry,fuel);
    }
    @Test void rejectedObjectAccessPrecedesLicenceAndHistoryReads(){
        UUID id=UUID.randomUUID();doThrow(new com.trackpro.exception.NotFoundException("Device not found")).when(directory).require(id,PlatformCapability.DEVICE_READ);
        assertThrows(com.trackpro.exception.NotFoundException.class,()->controller.history(id,null,80));
        verifyNoInteractions(gate,telemetry);
    }
}
