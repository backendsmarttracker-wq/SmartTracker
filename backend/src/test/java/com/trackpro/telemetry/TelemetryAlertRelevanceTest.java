package com.trackpro.telemetry;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelemetryAlertRelevanceTest {
    static DeviceFrame.Builder heartbeat(){return DeviceFrame.builder().imei("990000000000001").powerCut(false).gsmSignal(4).rawPayload("02060400");}

    @Test void onlyParkedHeartbeatsWithoutChangesSkipTheAlertQueue(){
        var lookups=new AtomicInteger();
        assertFalse(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).build(),()->{lookups.incrementAndGet();return false;}));
        assertFalse(TelemetryService.canTriggerAlertRules(heartbeat().build(),()->{throw new AssertionError("unknown ignition needs no lookup");}));
        assertEquals(1,lookups.get());
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).build(),()->true),"ignition switched off");
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).build(),()->null),"no earlier ignition state");
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(true).build(),()->true),"idling is measured from heartbeats");
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).powerCut(true).build(),()->false));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).gpsFix(false).build(),()->false));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).rawPayload("SOS alarm").build(),()->false));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).voltageMv(11000).build(),()->false));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).latitude(6.5).longitude(3.4).build(),()->false));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).satellites(0).build(),()->false));
    }

    @Test void heartbeatsThatCanChangeAnAlarmStateAreQueued(){
        java.util.function.Supplier<Boolean> off=()->false,none=()->null,on=()->true;
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).alarm(DeviceAlarm.SOS).build(),off,none,none));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).lowInternalBattery(true).build(),off,none,none));
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).build(),off,on,none),"power restored after a cut");
        assertTrue(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).lowInternalBattery(false).build(),off,off,on),"battery recovered");
        assertFalse(TelemetryService.canTriggerAlertRules(heartbeat().ignition(false).lowInternalBattery(false).build(),off,off,off));
    }

    record Status(Boolean getIgnition,Integer getVoltageMv,Integer getGsmSignal,Boolean getPowerCut,Boolean getLowInternalBattery,String getVoltageText,Instant getEventTime) implements TelemetryEventRepository.ReportedStatus {
        Status(Boolean ignition,Integer voltageMv,Integer gsmSignal,Boolean powerCut,Boolean lowInternalBattery,String voltageText){this(ignition,voltageMv,gsmSignal,powerCut,lowInternalBattery,voltageText,null);}
    }
    private static TelemetryEvent report(DeviceEntity device,Instant at){var event=new TelemetryEvent();event.setDevice(device);event.setEventTime(at);event.setReceivedAt(at);return event;}
    private static TelemetryService service(TelemetryEventRepository telemetry){
        return new TelemetryService(mock(DeviceRepository.class),telemetry,mock(FuelReadingRepository.class),null,null,null,Optional.empty(),Optional.empty(),null,null,Optional.empty(),null,null);
    }
    private static DeviceEntity device(){var device=new DeviceEntity();device.setId(UUID.randomUUID());device.setImei("990000000000001");return device;}

    @Test void valuesReportedUnderThePreviousAccountAreNotCarriedOver(){
        var telemetry=mock(TelemetryEventRepository.class);var device=device();var transfer=Instant.parse("2026-12-01T00:00:00Z");device.setDataVisibleFrom(transfer);
        when(telemetry.findRecentStatus(any(),any())).thenReturn(java.util.List.of(
            new Status(true,null,null,null,null,null,transfer.plusSeconds(60)),
            new Status(false,12600,1,true,true,null,transfer.minusSeconds(60))));
        assertNull(service(telemetry).lastKnownVoltageMv(device));
    }

    /** A tracker that never sends a voltage must cost one bounded read, never a search through its whole history. */
    @Test void aTrackerThatNeverReportsVoltageCostsOneBoundedReadAndATransferInvalidatesTheCache(){
        var telemetry=mock(TelemetryEventRepository.class);var service=service(telemetry);var device=device();
        for(int row=0;row<50;row++)assertNull(service.toDtoWithLastKnownVoltage(report(device,Instant.now())).voltageMv());
        for(int row=0;row<50;row++)assertNull(service.composeLatestTelemetry(report(device,Instant.now()),null).voltageMv());
        var page=org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        verify(telemetry,times(1)).findRecentStatus(eq(device.getId()),page.capture());
        assertEquals(TelemetryService.LAST_KNOWN_REPORTS,page.getValue().getPageSize());assertEquals(0,page.getValue().getOffset());
        verifyNoMoreInteractions(telemetry);

        var reported=report(device,Instant.now());reported.setVoltageMv(12400);
        assertEquals(12400,service.composeLatestTelemetry(reported,null).voltageMv());
        device.setDataVisibleFrom(Instant.now());
        assertNull(service.lastKnownVoltageMv(device),"a transfer boundary must not reuse the previous account's values");
        verify(telemetry,times(2)).findRecentStatus(eq(device.getId()),any());
    }

    @Test void latestTelemetryFillsFieldsMissingFromTheNewestReportWithTheNewestKnownValue(){
        var telemetry=mock(TelemetryEventRepository.class);var service=service(telemetry);var device=device();
        when(telemetry.findRecentStatus(eq(device.getId()),any())).thenReturn(List.of(
            new Status(null,null,null,null,null,null),
            new Status(true,0,3,false,false,null),
            new Status(false,12600,1,true,true,null)));
        var latest=service.composeLatestTelemetry(report(device,Instant.now()),null);
        assertEquals(true,latest.ignition());assertEquals(12600,latest.voltageMv(),"zero is not a vehicle voltage");
        assertEquals(3,latest.gsmSignal());assertEquals(false,latest.powerCut());assertEquals(false,latest.lowInternalBattery());
    }

    @Test void speedWithoutARecentFixIsZeroOnlyForAParkedVehicle(){
        var service=service(mock(TelemetryEventRepository.class));var device=device();Instant now=Instant.now();
        var position=report(device,now.minusSeconds(3600));position.setLatitude(6.5);position.setLongitude(3.4);position.setSpeedKph(40d);
        var heartbeat=report(device,now);
        heartbeat.setIgnition(true);assertNull(service.composeLatestTelemetry(heartbeat,position).speedKph(),"a running vehicle without a fix has no known speed");
        heartbeat.setIgnition(false);assertEquals(0d,service.composeLatestTelemetry(heartbeat,position).speedKph());
        position.setEventTime(now.minusSeconds(30));assertEquals(40d,service.composeLatestTelemetry(heartbeat,position).speedKph());
    }

    @Test void livePushCarriesTheCalibratedOdometer(){
        var device=device();device.setOdometerSource("HARDWARE");device.setOdometerOffsetM(1000L);
        var event=report(device,Instant.now());event.setOdometerM(5000L);event.setPowerCut(true);
        assertEquals(6000L,TelemetryService.toLiveDto(event).odometerM());assertEquals(true,TelemetryService.toLiveDto(event).powerCut());
        var gps=device();gps.setGpsOdometerM(700L);assertEquals(700L,TelemetryService.toLiveDto(report(gps,Instant.now())).odometerM());
    }
}
