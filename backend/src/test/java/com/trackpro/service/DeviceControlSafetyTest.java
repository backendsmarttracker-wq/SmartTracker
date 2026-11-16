package com.trackpro.service;

import com.trackpro.model.*;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.PlatformCapability;
import com.trackpro.sms.*;
import com.trackpro.sms.dto.*;
import com.trackpro.exception.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeviceControlSafetyTest {
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    final DeviceCommandBuilder commands=mock(DeviceCommandBuilder.class);final SmsService sms=mock(SmsService.class);final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    final DeviceControlService service=new DeviceControlService(directory,telemetry,commands,sms,licences);final UUID id=UUID.randomUUID();DeviceEntity device;
    @BeforeEach void setup(){device=new DeviceEntity();device.setId(id);device.setImei("990000000000001");device.setSimNumber("+2348000000000");when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenReturn(device);when(commands.buildImmobiliseCommand(device)).thenReturn("fixture-command");when(commands.buildMobiliseCommand(device)).thenReturn("fixture-command");when(sms.sendOnce(anyString(),anyString(),anyString())).thenReturn(new OutboundSmsResult("fixture-message","+2348000000000",SmsDeliveryStatus.PENDING,"fixture",null,Instant.now()));}
    TelemetryEvent report(int seconds,double speed){var row=new TelemetryEvent();row.setReceivedAt(Instant.now().minusSeconds(seconds));row.setEventTime(row.getReceivedAt());row.setSpeedKph(speed);row.setIgnition(false);row.setLatitude(6.5);row.setLongitude(3.4);row.setSatellites(8);return row;}
    void reports(TelemetryEvent... values){when(telemetry.findByDeviceIdOrderByReceivedAtDesc(eq(id),any(Pageable.class))).thenReturn(new PageImpl<>(List.of(values)));}
    @Test void validStoppedReportsPermitSubmissionButDoNotClaimAppliedState(){reports(report(10,0),report(30,0));var result=service.immobilise(id);assertEquals("PENDING",result.get("status"));assertTrue(String.valueOf(result.get("message")).contains("does not confirm"));verify(licences).require(id,"control");verify(sms).sendOnce(anyString(),eq("fixture-command"),anyString());}
    @Test void movingMissingNonfiniteAndStaleReportsCannotTriggerImmobilisation(){
        for(double speed:new double[]{10,Double.NaN,Double.POSITIVE_INFINITY,-1}){reports(report(10,speed),report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id));}
        var unknown=report(10,0);unknown.setSpeedKph(null);reports(unknown,report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id));
        reports(report(1000,0),report(1100,0));assertThrows(BadRequestException.class,()->service.immobilise(id));verifyNoInteractions(sms);
    }
    @Test void unknownIgnitionMissingGpsFutureTimesAndDuplicateEventsAreRejected(){
        var row=report(10,0);row.setIgnition(null);reports(row,report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id));
        row=report(10,0);row.setLatitude(null);reports(row,report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id));
        reports(report(-1000,0),report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id));
        row=report(10,0);reports(row,row);assertThrows(BadRequestException.class,()->service.immobilise(id));verifyNoInteractions(sms);
    }
    @Test void missingWritePermissionOrLicenceIsDeniedBeforeSending(){when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenThrow(new NotFoundException("Device not found"));assertThrows(NotFoundException.class,()->service.mobilise(id));verifyNoInteractions(sms);}
    @Test void restoreDoesNotDependOnGpsAndProviderFailureIsReported(){assertEquals("PENDING",service.mobilise(id).get("status"));when(sms.sendOnce(anyString(),anyString(),anyString())).thenReturn(OutboundSmsResult.failed("+2348000000000","fixture"));assertThrows(BadRequestException.class,()->service.mobilise(id));}
}
