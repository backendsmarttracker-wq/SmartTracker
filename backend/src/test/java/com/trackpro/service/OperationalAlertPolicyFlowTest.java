package com.trackpro.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.*;
import com.trackpro.alert.config.AlertThresholds;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.rules.FuelAnomalyRule;
import com.trackpro.alert.service.AlertService;
import com.trackpro.config.TelemetryProperties;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.scorecard.DriverScoreService;
import com.trackpro.telemetry.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OperationalAlertPolicyFlowTest {
    final OperationalAlertPolicyService policies=mock(OperationalAlertPolicyService.class);
    DeviceEntity device(){var device=new DeviceEntity();device.setId(UUID.randomUUID());device.setImei("123456789012345");return device;}
    @Test void trackerFuelUsesSavedThresholdAndDisableSwitch(){
        var device=device();var rule=new FuelAnomalyRule(Optional.empty(),new AlertThresholds(null,null,null,null,null));ReflectionTestUtils.setField(rule,"alertPolicies",policies);
        var frame=DeviceFrame.builder().eventTime(Instant.now()).fuelLevelPct(20d).build();
        when(policies.fuel(eq(device),any())).thenReturn(new OperationalAlertPolicyService.FuelPolicy(true,25,false,10,5));
        assertEquals(AlertType.LOW_FUEL,rule.evaluate(frame,null,device,null).get(0).alertType());
        when(policies.fuel(eq(device),any())).thenReturn(new OperationalAlertPolicyService.FuelPolicy(false,25,false,10,5));assertTrue(rule.evaluate(frame,null,device,null).isEmpty());
    }
    @Test void sensorFuelUsesTheSameSavedThresholdAndDisableSwitch(){
        var device=device();var alerts=mock(AlertService.class);
        var service=new TelemetryService(null,null,null,null,null,null,Optional.empty(),Optional.empty(),null,alerts,Optional.empty(),null,null);ReflectionTestUtils.setField(service,"alertPolicies",policies);
        var reading=new FuelReading();reading.setEventTime(Instant.now());reading.setFuelLevelPct(20d);
        when(policies.fuel(eq(device),any())).thenReturn(new OperationalAlertPolicyService.FuelPolicy(true,25,false,10,5));
        ReflectionTestUtils.invokeMethod(service,"evaluateFuelSensorAlerts",device,reading,Optional.empty());verify(alerts).fire(argThat(event->event.alertType()==AlertType.LOW_FUEL));
        clearInvocations(alerts);when(policies.fuel(eq(device),any())).thenReturn(new OperationalAlertPolicyService.FuelPolicy(false,25,false,10,5));
        ReflectionTestUtils.invokeMethod(service,"evaluateFuelSensorAlerts",device,reading,Optional.empty());verifyNoInteractions(alerts);
    }
    @Test void cameraSeverityAndDisablePolicyPreventAlertPersistence(){
        var device=device();device.setDeviceType("Dashcam");var devices=mock(DeviceRepository.class);when(devices.findById(device.getId())).thenReturn(Optional.of(device));
        var records=mock(DeviceAlertRepository.class);var ws=mock(SimpMessagingTemplate.class);
        var props=new TelemetryProperties(new TelemetryProperties.Tcp(0,0,false),new TelemetryProperties.Mqtt("","","","","",false));
        var service=new AlertService(records,devices,ws,props,new ObjectMapper(),Optional.empty(),mock(DriverScoreService.class));ReflectionTestUtils.setField(service,"alertPolicies",policies);
        var event=AlertEvent.builder().deviceId(device.getId()).alertType(AlertType.DASHCAM_ALERT).severity(AlertSeverity.MEDIUM).alertTime(Instant.now()).build();
        when(policies.video(device)).thenReturn(new OperationalAlertPolicyService.VideoPolicy(true,AlertSeverity.HIGH));service.fire(event);verifyNoInteractions(records,ws);
        when(policies.video(device)).thenReturn(new OperationalAlertPolicyService.VideoPolicy(false,AlertSeverity.LOW));service.fire(event);verifyNoInteractions(records,ws);
        when(policies.video(device)).thenReturn(new OperationalAlertPolicyService.VideoPolicy(true,AlertSeverity.LOW));service.fire(event);verify(records).save(any(DeviceAlert.class));
    }
}
