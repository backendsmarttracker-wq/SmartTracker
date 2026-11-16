package com.trackpro.controller;
import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.PlatformCapability;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlaybackBoundaryTest {
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    final PlaybackController controller=new PlaybackController(directory,telemetry,licences);
    final UUID id=UUID.randomUUID(),account=UUID.randomUUID();final Instant from=Instant.parse("2026-11-01T00:00:00Z"),to=from.plusSeconds(3600);
    void vehicle(){var row=new DeviceEntity();row.setId(id);var org=new OrganisationEntity();org.setId(account);row.setOrganisation(org);when(directory.require(id,PlatformCapability.DEVICE_READ)).thenReturn(row);}
    TelemetryEvent point(double latitude,double longitude,int minute){var point=new TelemetryEvent();point.setLatitude(latitude);point.setLongitude(longitude);point.setEventTime(from.plusSeconds(minute*60L));return point;}
    @Test void missingLicenceStopsHistoryBeforeTelemetryQueries(){vehicle();doThrow(new org.springframework.security.access.AccessDeniedException("Licence required")).when(licences).require(id,"history");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.playback(id,from,to,100,null));verifyNoInteractions(telemetry);}
    @Test void explicitEmptyOrForeignSelectionCannotFallBackToAll(){vehicle();assertThrows(NotFoundException.class,()->controller.playback(id,from,to,100,List.of()));assertThrows(NotFoundException.class,()->controller.playback(id,from,to,100,List.of(UUID.randomUUID())));verifyNoInteractions(telemetry,licences);}
    @Test void invalidExplicitSelectionsAndOversizedRequestsFailBeforeReadingHistory(){doThrow(new org.springframework.security.access.AccessDeniedException("Foreign selection")).when(directory).validateSelection(any());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.playback(id,from,to,100,List.of(account)));assertThrows(BadRequestException.class,()->controller.playback(id,from,to,10001,null));verifyNoInteractions(telemetry,licences);}
    @Test void partialHistoryIsDeclaredAndInvalidCoordinatesAreNotDrawn(){vehicle();when(telemetry.findPlayback(eq(id),eq(from),eq(to),any())).thenReturn(List.of(point(0,0,0),point(0,180,1),point(1,1,2)));var result=controller.playback(id,from,to,2,List.of(account));assertTrue(result.truncated());assertEquals(2,result.points().size());assertTrue(Double.isFinite(result.distanceM()));assertTrue(result.distanceM()>20000000);verify(licences).require(id,"history");
      when(telemetry.findPlayback(eq(id),eq(from),eq(to),any())).thenReturn(List.of(point(Double.NaN,0,0),point(91,0,1)));assertTrue(controller.playback(id,from,to,2,null).points().isEmpty());}
}
