package com.trackpro.service;

import com.trackpro.alert.service.AlertService;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop"})
@ActiveProfiles("test") @Import(FuelDetectionService.class)
class FuelEvidenceIntegrationTest {
    @Autowired FuelDetectionService detection;
    @Autowired FuelDetectionRepository events;
    @Autowired FuelReadingRepository readings;
    @Autowired DeviceRepository devices;
    @Autowired OrganisationRepository organisations;
    @Autowired TelemetryEventRepository telemetry;
    @MockitoBean AlertService alerts;
    @MockitoBean DeviceLicenceGate licences;
    @MockitoBean EffectiveFuelPolicy policies;
    @MockitoBean FuelEventAlertLifecycle lifecycle;
    DeviceEntity tracker,sensor;
    Instant start;
    @BeforeEach void setup(){
        var account=new OrganisationEntity();account.setName("Evidence test");account.setSlug("evidence-"+UUID.randomUUID());account.setAdminEmail("test@example.test");account=organisations.saveAndFlush(account);
        tracker=device("Tracker",account);sensor=device("Tank",account);sensor.setDeviceType("Fuel Sensor");sensor.setGatewayDevice(tracker);sensor.setTankCapacityLiters(100d);devices.saveAndFlush(sensor);
        start=Instant.now().minusSeconds(1200).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        when(policies.forSensor(any())).thenReturn(new OperationalAlertPolicyService.FuelPolicy(true,15,true,10,5));
        when(licences.permits(any(),eq("fuel"))).thenReturn(true);
    }
    DeviceEntity device(String name,OrganisationEntity account){var d=new DeviceEntity();d.setName(name);d.setImei(UUID.randomUUID().toString().replace("-",""));d.setOrganisation(account);return devices.saveAndFlush(d);}
    FuelReading sample(int seconds,Double liters,double speed,boolean observe){
        var fix=new TelemetryEvent();fix.setDevice(tracker);fix.setEventTime(start.plusSeconds(seconds));fix.setLatitude(6d);fix.setLongitude(3d);fix.setGpsFix(true);fix.setSpeedKph(speed);telemetry.saveAndFlush(fix);
        var row=new FuelReading();row.setDevice(sensor);row.setEventTime(start.plusSeconds(seconds));row.setFuelLiters(liters);row=readings.saveAndFlush(row);if(observe)detection.observe(row);return row;
    }
    FuelDetection event(){var rows=events.findAll();assertEquals(1,rows.size());return rows.get(0);}
    @Test void steppedRefuelAccumulatesFromStableBaselineAndWaitsForDrivingEvidence(){
        sample(0,80d,0,true);sample(30,80d,0,true);sample(60,82d,0,true);sample(90,84d,0,true);sample(120,86d,0,true);
        sample(150,90d,0,true);sample(180,94d,0,true);sample(210,100d,0,true);
        sample(270,100d,0,true);sample(330,100d,0,true);sample(390,100d,0,true);
        assertEquals("PENDING",event().status);
        sample(420,100d,20,true);sample(450,100d,20,true);sample(480,100d,20,true);
        assertEquals("CONFIRMED",event().status);assertEquals(20,event().volumeLiters,.001);
    }
    @Test void gradualDrivingBurnDoesNotBecomeAStationaryDrain(){
        sample(0,80d,40,true);sample(30,80d,40,true);
        for(int i=1;i<=8;i++)sample(30+i*30,80d-i*2,40,true);
        assertTrue(events.findAll().isEmpty());
    }
    @Test void parkedDrainNeedsContinuousEvidenceAndRecoveredLateReadingsCanRepairAGap(){
        sample(0,80d,0,true);sample(30,80d,0,true);sample(60,60d,0,true);
        sample(420,60d,0,true);sample(480,60d,0,true);
        assertEquals("PENDING",event().status);assertTrue(event().coverageGap);
        sample(120,60d,0,false);sample(180,60d,0,false);sample(240,60d,0,false);
        detection.reassess(event());
        assertEquals("CONFIRMED",event().status);assertFalse(event().coverageGap);assertEquals(20,event().volumeLiters,.001);
    }
    @Test void invalidObservationPreventsAutomaticConfirmation(){
        sample(0,80d,0,true);sample(30,80d,0,true);sample(60,60d,0,true);
        sample(120,null,0,true);sample(180,60d,0,true);sample(240,60d,0,true);sample(300,60d,0,true);
        assertNotEquals("CONFIRMED",event().status);
        detection.reassess(event());assertNotEquals("CONFIRMED",event().status);
    }
    @Test void manualFalseDecisionSurvivesReassessment(){
        sample(0,80d,0,true);sample(30,80d,0,true);sample(60,60d,0,true);
        var row=event();row.status="FALSE";row.reviewedAt=Instant.now();row.reviewedBy=UUID.randomUUID();events.saveAndFlush(row);
        sample(120,60d,0,false);sample(180,60d,0,false);sample(240,60d,0,false);
        detection.reassess(row);assertEquals("FALSE",row.status);
    }
    @Test void aNewCalibrationCannotUseThePreviousSignalAsItsBaseline(){
        sample(0,80d,0,true);sample(30,80d,0,true);sensor.setFuelConfigurationAt(start.plusSeconds(45));devices.saveAndFlush(sensor);
        sample(60,20d,0,true);assertTrue(events.findAll().isEmpty());
    }
    @Test void recoveryAfterInitialConfirmationRetractsTheAutomaticClaim(){
        sample(0,80d,0,true);sample(30,80d,0,true);sample(60,60d,0,true);
        sample(120,60d,0,true);sample(180,60d,0,true);sample(240,60d,0,true);
        assertEquals("CONFIRMED",event().status);
        sample(300,80d,0,false);detection.reassess(event());
        assertEquals("FALSE",event().status);verify(lifecycle,atLeastOnce()).synchronize(any());
    }
}
