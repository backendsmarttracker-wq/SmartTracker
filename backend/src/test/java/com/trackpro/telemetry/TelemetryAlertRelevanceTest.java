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

    @Test void historyRowsOfATrackerThatNeverReportedVoltageSearchPayloadsOnceAndATransferInvalidatesTheCache(){
        var telemetry=mock(TelemetryEventRepository.class);
        var service=new TelemetryService(mock(DeviceRepository.class),telemetry,mock(FuelReadingRepository.class),null,null,null,Optional.empty(),Optional.empty(),null,null,Optional.empty(),null,null);
        var device=new DeviceEntity();device.setId(UUID.randomUUID());device.setImei("990000000000001");
        when(telemetry.findTopByDeviceIdAndVoltageMvBetweenOrderByReceivedAtDesc(eq(device.getId()),anyInt(),anyInt())).thenReturn(Optional.empty());
        when(telemetry.findTopByDeviceIdAndRawPayloadContainingIgnoreCaseOrderByReceivedAtDesc(device.getId(),"BAT VOL")).thenReturn(Optional.empty());
        for(int row=0;row<50;row++){var event=new TelemetryEvent();event.setDevice(device);event.setEventTime(Instant.now());assertNull(service.toDtoWithLastKnownVoltage(event).voltageMv());}
        verify(telemetry,times(1)).findTopByDeviceIdAndRawPayloadContainingIgnoreCaseOrderByReceivedAtDesc(device.getId(),"BAT VOL");

        var reported=new TelemetryEvent();reported.setDevice(device);reported.setEventTime(Instant.now());reported.setVoltageMv(12400);
        assertEquals(12400,service.composeLatestTelemetry(reported,null).voltageMv());
        assertEquals(12400,service.lastKnownVoltageMv(device));
        device.setDataVisibleFrom(Instant.now());
        assertNull(service.lastKnownVoltageMv(device),"a transfer boundary must not reuse the previous account's voltage");
        verify(telemetry,times(2)).findTopByDeviceIdAndVoltageMvBetweenOrderByReceivedAtDesc(eq(device.getId()),anyInt(),anyInt());
    }
}
