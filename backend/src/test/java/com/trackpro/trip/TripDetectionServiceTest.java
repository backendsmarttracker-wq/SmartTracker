package com.trackpro.trip;
import com.trackpro.model.*;
import com.trackpro.repository.TripRepository;
import com.trackpro.scorecard.DriverScoreService;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class TripDetectionServiceTest {
    final TripRepository rows=mock(TripRepository.class);final DriverScoreService scores=mock(DriverScoreService.class);
    final TripDetectionService service=new TripDetectionService(rows,scores);
    final DeviceEntity device=new DeviceEntity();final Instant start=Instant.now().minusSeconds(600);
    TripDetectionServiceTest(){device.setId(UUID.randomUUID());}
    DeviceFrame frame(Instant at,boolean ignition,double speed){return DeviceFrame.builder().imei("990000000000001").eventTime(at).ignition(ignition).speedKph(speed).build();}
    TripEntity active(){var row=new TripEntity();row.setId(UUID.randomUUID());row.setDevice(device);row.setStartedAt(start);row.setLastLocationAt(start);when(rows.findFirstByDeviceIdAndStatusOrderByStartedAtDesc(device.getId(),"IN_PROGRESS")).thenReturn(Optional.of(row));when(rows.findLockedById(row.getId())).thenReturn(Optional.of(row));return row;}
    @Test void journeysAreRecordedWithoutInventingADriverFromAnAdministrator(){
        var admin=new UserEntity();admin.setId(UUID.randomUUID());var role=new RoleEntity();role.setName(RoleName.ADMIN);admin.setRoles(new HashSet<>(List.of(role)));device.setOwner(admin);
        service.processTelemetry(frame(start,true,30),device);
        verify(rows).save(argThat(row->row.getDriver()==null&&row.getDevice()==device&&"IN_PROGRESS".equals(row.getStatus())));verifyNoInteractions(scores);
    }
    @Test void stationaryTimePersistsAcrossReportsAndClosesAtTheStopTime(){
        var row=active();Instant stop=start.plusSeconds(120);
        service.processTelemetry(frame(stop,false,0),device);assertEquals(stop,row.getStationarySince());
        service.processTelemetry(frame(stop.plusSeconds(60),false,0),device);assertEquals(stop,row.getStationarySince());assertEquals("IN_PROGRESS",row.getStatus());
        service.processTelemetry(frame(stop.plusSeconds(121),false,0),device);assertEquals("COMPLETED",row.getStatus());assertEquals(stop,row.getEndedAt());verifyNoInteractions(scores);
    }
    @Test void movementClearsTheStopTimerAndLateSamplesDoNotMoveTimeBackwards(){
        var row=active();var stop=start.plusSeconds(60);service.processTelemetry(frame(stop,false,0),device);
        var resumed=stop.plusSeconds(30);service.processTelemetry(frame(resumed,true,30),device);assertNull(row.getStationarySince());
        service.processTelemetry(frame(stop,false,0),device);assertNull(row.getStationarySince());assertEquals(resumed,row.getLastLocationAt());assertEquals("IN_PROGRESS",row.getStatus());
    }
    @Test void cleanupRechecksLockedStateAndClosesWithoutRedisOrAnAssignedDriver(){
        var row=active();row.setStationarySince(start.plusSeconds(10));row.setLastLocationAt(start.plusSeconds(20));
        service.closeIfStale(row.getId(),start.minusSeconds(1),start.plusSeconds(130));assertEquals("COMPLETED",row.getStatus());assertEquals(start.plusSeconds(10),row.getEndedAt());verifyNoInteractions(scores);
        service.forceFinalize(row.getId());assertEquals(start.plusSeconds(10),row.getEndedAt());
    }
    @Test void cleanupCannotCloseATripWhichResumedAfterItsCandidateWasRead(){
        var row=active();row.setLastLocationAt(Instant.now());service.closeIfStale(row.getId(),start.plusSeconds(1),start.plusSeconds(1));assertEquals("IN_PROGRESS",row.getStatus());assertNull(row.getEndedAt());
    }
}
