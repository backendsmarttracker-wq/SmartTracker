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
    final PlaybackController controller=new PlaybackController(directory,telemetry,licences,org.mockito.Mockito.mock(com.trackpro.repository.DeviceAlertRepository.class));
    final UUID id=UUID.randomUUID(),account=UUID.randomUUID();final Instant from=Instant.parse("2026-11-01T00:00:00Z"),to=from.plusSeconds(3600);
    void vehicle(){var row=new DeviceEntity();row.setId(id);var org=new OrganisationEntity();org.setId(account);row.setOrganisation(org);when(directory.require(id,PlatformCapability.DEVICE_READ)).thenReturn(row);}
    com.trackpro.repository.PlaybackSample point(double latitude,double longitude,int minute){return point(latitude,longitude,minute,0);}
    com.trackpro.repository.PlaybackSample point(double latitude,double longitude,int minute,double speed){return new com.trackpro.repository.PlaybackSample(UUID.randomUUID(),from.plusSeconds(minute*60L),from.plusSeconds(minute*60L),latitude,longitude,speed,0.0,null,null);}
    @Test void missingLicenceStopsHistoryBeforeTelemetryQueries(){vehicle();doThrow(new org.springframework.security.access.AccessDeniedException("Licence required")).when(licences).require(id,"history");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.playback(id,from,to,100,null));verifyNoInteractions(telemetry);}
    @Test void explicitEmptyOrForeignSelectionCannotFallBackToAll(){vehicle();assertThrows(NotFoundException.class,()->controller.playback(id,from,to,100,List.of()));assertThrows(NotFoundException.class,()->controller.playback(id,from,to,100,List.of(UUID.randomUUID())));verifyNoInteractions(telemetry,licences);}
    @Test void invalidExplicitSelectionsAndOversizedRequestsFailBeforeReadingHistory(){doThrow(new org.springframework.security.access.AccessDeniedException("Foreign selection")).when(directory).validateSelection(any());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->controller.playback(id,from,to,100,List.of(account)));assertThrows(BadRequestException.class,()->controller.playback(id,from,to,10001,null));verifyNoInteractions(telemetry,licences);}
    @Test void partialHistoryIsDeclaredAndInvalidCoordinatesAreNotDrawn(){vehicle();when(telemetry.findPlaybackSamples(eq(id),eq(from),eq(to),any())).thenReturn(List.of(point(0,0,0),point(0,180,1),point(1,1,2)));var result=controller.playback(id,from,to,2,List.of(account));assertFalse(result.truncated());assertEquals(2,result.points().size());assertEquals(0,result.distanceM(),"Impossible GPS jumps do not inflate totals");verify(licences).require(id,"history");
      when(telemetry.findPlaybackSamples(eq(id),eq(from),eq(to),any())).thenReturn(List.of(point(Double.NaN,0,0),point(91,0,1)));assertTrue(controller.playback(id,from,to,2,null).points().isEmpty());}
    @Test void parkedDriftIsNotDistanceAndTheRouteKeepsDrivingAcrossTheWholePeriod(){vehicle();
        var rows=new ArrayList<com.trackpro.repository.PlaybackSample>();
        for(int m=0;m<30;m++)rows.add(point(6.5+(m%2)*0.00005,3.3,m,0));          // parked overnight, ~5 m GPS drift
        for(int m=30;m<40;m++)rows.add(point(6.5+(m-29)*0.001,3.3,m,40));         // then ~1.1 km of driving
        when(telemetry.findPlaybackSamples(eq(id),eq(from),eq(to),any())).thenReturn(rows);
        var result=controller.playback(id,from,to,5000,null);
        assertFalse(result.truncated());
        assertTrue(result.distanceM()>1000&&result.distanceM()<1300,"distance "+result.distanceM());
        assertEquals(40.0,result.averageSpeedKph(),0.001);
        assertEquals(12,result.points().size(),"stop edges plus every moving sample");
        assertEquals(rows.get(rows.size()-1).id(),result.points().get(result.points().size()-1).id());
    }
}
