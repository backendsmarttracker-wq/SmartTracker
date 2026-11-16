package com.trackpro.service;

import com.trackpro.model.*;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.PlatformCapability;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.sms.*;
import com.trackpro.sms.dto.*;
import com.trackpro.exception.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Claim, dispatch-time re-verification and outcome with a real (H2) submission ledger. */
class DeviceControlSafetyTest {
    final DriverManagerDataSource source=new DriverManagerDataSource("jdbc:h2:mem:control_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000","sa","");
    final JdbcTemplate jdbc=new JdbcTemplate(source);
    final DataSourceTransactionManager manager=new DataSourceTransactionManager(source);
    final DeviceCommandLedger ledger=new DeviceCommandLedger(new NamedParameterJdbcTemplate(jdbc),manager);
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    final DeviceCommandBuilder commands=mock(DeviceCommandBuilder.class);final SmsService sms=mock(SmsService.class);final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    final CommandDispatchGuard guard=new CommandDispatchGuard(new NamedParameterJdbcTemplate(jdbc),directory,licences,ledger,manager);
    final DeviceControlService service=new DeviceControlService(directory,telemetry,commands,sms,licences,ledger,guard);
    final UUID id=UUID.randomUUID(),account=UUID.randomUUID(),actor=UUID.randomUUID();DeviceEntity device;
    UUID key=UUID.randomUUID();

    @BeforeEach void setup(){
        jdbc.execute("CREATE TABLE device_command_attempts(id UUID PRIMARY KEY,actor_id UUID,device_id UUID,action VARCHAR(20),status VARCHAR(20),message_id VARCHAR(160),created_at TIMESTAMP,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,sim_number VARCHAR(30))");
        jdbc.update("INSERT INTO devices VALUES(?,?,?)",id,account,"+2348000000000");
        var principal=new TrackProUserPrincipal(actor,"control@example.test","",true,List.of("FLEET_MANAGER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
        var organisation=new OrganisationEntity();organisation.setId(account);
        device=new DeviceEntity();device.setId(id);device.setOrganisation(organisation);device.setImei("990000000000001");device.setSimNumber("+2348000000000");
        when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenReturn(device);when(licences.permits(id,"control")).thenReturn(true);
        when(commands.buildImmobiliseCommand(device)).thenReturn("fixture-command");when(commands.buildMobiliseCommand(device)).thenReturn("fixture-command");
        when(sms.sendOnce(anyString(),anyString(),anyString())).thenReturn(new OutboundSmsResult("fixture-message","+2348000000000",SmsDeliveryStatus.PENDING,"fixture",null,Instant.now()));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    TelemetryEvent report(int seconds,double speed){var row=new TelemetryEvent();row.setReceivedAt(Instant.now().minusSeconds(seconds));row.setEventTime(row.getReceivedAt());row.setSpeedKph(speed);row.setIgnition(false);row.setLatitude(6.5);row.setLongitude(3.4);row.setSatellites(8);return row;}
    void reports(TelemetryEvent... values){when(telemetry.findByDeviceIdOrderByReceivedAtDesc(eq(id),any(Pageable.class))).thenReturn(new PageImpl<>(List.of(values)));}
    String ledgerStatus(){return jdbc.queryForObject("SELECT status FROM device_command_attempts WHERE id=?",String.class,key);}
    int attempts(){return jdbc.queryForObject("SELECT count(*) FROM device_command_attempts",Integer.class);}

    @Test void validStoppedReportsPermitSubmissionButDoNotClaimAppliedState(){reports(report(10,0),report(30,0));var result=service.immobilise(id,key);assertEquals("PENDING",result.get("status"));assertTrue(String.valueOf(result.get("message")).contains("does not confirm"));verify(licences).require(id,"control");verify(sms).sendOnce(anyString(),eq("fixture-command"),anyString());}
    @Test void claimDispatchAndOutcomeAreRecordedInTheLedger(){
        reports(report(10,0),report(30,0));service.immobilise(id,key);
        assertEquals("PENDING",ledgerStatus());assertEquals("fixture-message",jdbc.queryForObject("SELECT message_id FROM device_command_attempts WHERE id=?",String.class,key));
        verify(directory,times(2)).require(id,PlatformCapability.DEVICE_MANAGE);verify(licences).permits(id,"control");
    }
    @Test void retriedKeyReturnsStoredOutcomeBeforeTheMotionInterlockAndNeverResends(){
        reports(report(10,0),report(30,0));service.immobilise(id,key);
        reports(report(10,40),report(30,40));
        var retry=service.immobilise(id,key);
        assertEquals("PENDING",retry.get("status"));assertEquals("fixture-message",retry.get("messageId"));
        verify(sms,times(1)).sendOnce(anyString(),anyString(),anyString());assertEquals(1,attempts());
    }
    @Test void missingKeyIsRejectedBeforeAnyClaimOrSend(){
        assertThrows(BadRequestException.class,()->service.mobilise(id,null));assertThrows(BadRequestException.class,()->service.immobilise(id,null));
        verifyNoInteractions(sms);assertEquals(0,attempts());
    }
    @Test void accountChangedAfterClaimIsRejectedWithoutSending(){
        jdbc.update("UPDATE devices SET organisation_id=? WHERE id=?",UUID.randomUUID(),id);
        assertThrows(CommandDispatchGuard.Rejected.class,()->service.mobilise(id,key));
        assertEquals("REJECTED",ledgerStatus());verifyNoInteractions(sms);
        assertEquals("REJECTED",service.mobilise(id,key).get("status"));verifyNoInteractions(sms);
    }
    @Test void simChangedAfterAuthorisationIsRejectedWithoutSending(){
        jdbc.update("UPDATE devices SET sim_number='+2348000000099' WHERE id=?",id);
        assertThrows(CommandDispatchGuard.Rejected.class,()->service.mobilise(id,key));assertEquals("REJECTED",ledgerStatus());verifyNoInteractions(sms);
    }
    @Test void licenceOrScopeLostAtDispatchIsRejectedWithoutSending(){
        when(licences.permits(id,"control")).thenReturn(false);
        assertThrows(CommandDispatchGuard.Rejected.class,()->service.mobilise(id,key));assertEquals("REJECTED",ledgerStatus());
        key=UUID.randomUUID();when(licences.permits(id,"control")).thenReturn(true);
        when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenReturn(device).thenThrow(new NotFoundException("Device not found"));
        assertThrows(CommandDispatchGuard.Rejected.class,()->service.mobilise(id,key));assertEquals("REJECTED",ledgerStatus());verifyNoInteractions(sms);
    }
    @Test void ambiguousProviderFailureIsUnconfirmedAndNotRetried(){
        when(sms.sendOnce(anyString(),anyString(),anyString())).thenThrow(new IllegalStateException("timeout"));
        assertThrows(BadRequestException.class,()->service.mobilise(id,key));assertEquals("UNCONFIRMED",ledgerStatus());
        var retry=service.mobilise(id,key);assertEquals("UNCONFIRMED",retry.get("status"));verify(sms,times(1)).sendOnce(anyString(),anyString(),anyString());
    }
    @Test void movingMissingNonfiniteAndStaleReportsCannotTriggerImmobilisation(){
        for(double speed:new double[]{10,Double.NaN,Double.POSITIVE_INFINITY,-1}){reports(report(10,speed),report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id,key));}
        var unknown=report(10,0);unknown.setSpeedKph(null);reports(unknown,report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id,key));
        reports(report(1000,0),report(1100,0));assertThrows(BadRequestException.class,()->service.immobilise(id,key));verifyNoInteractions(sms);assertEquals(0,attempts());
    }
    @Test void unknownIgnitionMissingGpsFutureTimesAndDuplicateEventsAreRejected(){
        var row=report(10,0);row.setIgnition(null);reports(row,report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id,key));
        row=report(10,0);row.setLatitude(null);reports(row,report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id,key));
        reports(report(-1000,0),report(30,0));assertThrows(BadRequestException.class,()->service.immobilise(id,key));
        row=report(10,0);reports(row,row);assertThrows(BadRequestException.class,()->service.immobilise(id,key));verifyNoInteractions(sms);
    }
    @Test void missingWritePermissionOrLicenceIsDeniedBeforeSending(){when(directory.require(id,PlatformCapability.DEVICE_MANAGE)).thenThrow(new NotFoundException("Device not found"));assertThrows(NotFoundException.class,()->service.mobilise(id,key));verifyNoInteractions(sms);assertEquals(0,attempts());}
    @Test void restoreDoesNotDependOnGpsAndProviderFailureIsReported(){assertEquals("PENDING",service.mobilise(id,key).get("status"));key=UUID.randomUUID();when(sms.sendOnce(anyString(),anyString(),anyString())).thenReturn(OutboundSmsResult.failed("+2348000000000","fixture"));assertThrows(BadRequestException.class,()->service.mobilise(id,key));assertEquals("FAILED",ledgerStatus());}
}
