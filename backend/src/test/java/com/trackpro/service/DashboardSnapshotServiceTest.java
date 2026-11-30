package com.trackpro.service;

import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DashboardSnapshotServiceTest {
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    final AccountScopeResolver resolver=mock(AccountScopeResolver.class);
    final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final WorkspaceAccessService access=mock(WorkspaceAccessService.class);
    JdbcTemplate jdbc;DashboardSnapshotService service;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:dashboard_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,owner_user_id UUID,device_type VARCHAR(32),gateway_device_id UUID,data_visible_from TIMESTAMP,tank_capacity_liters DOUBLE,archived_at TIMESTAMP WITH TIME ZONE,last_communication_at TIMESTAMP WITH TIME ZONE,fuel_configuration_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE device_user_assignments(device_id UUID,user_id UUID)");jdbc.execute("CREATE TABLE device_account_links(device_id UUID,organisation_id UUID)");
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY,parent_id UUID,status VARCHAR(32),trial_expires_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE licence_policies(organisation_id UUID PRIMARY KEY,grace_days INT DEFAULT 0,auto_renew BOOLEAN DEFAULT false,lead_days INT DEFAULT 0,authorised_by UUID,token_version BIGINT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE licence_packs(id UUID PRIMARY KEY,organisation_id UUID,plan VARCHAR(32),revoked BOOLEAN)");
        jdbc.execute("CREATE TABLE licence_slots(id UUID PRIMARY KEY,pack_id UUID,device_id UUID,expires_at TIMESTAMP)");
        for(var account:List.of(own,foreign))jdbc.update("INSERT INTO organisations(id,parent_id,status) VALUES(?,NULL,'active')",account);

        jdbc.execute("CREATE TABLE telemetry_events(id UUID PRIMARY KEY,device_id UUID,received_at TIMESTAMP,speed_kph DOUBLE,voltage_mv INT,ignition BOOLEAN,event_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,latitude DOUBLE DEFAULT 6.5,longitude DOUBLE DEFAULT 3.4,satellites INT DEFAULT 8)");
        // Readers use the ingestion-maintained latest-state table; here it is derived from the seeded history with the same ordering.
        jdbc.execute("CREATE VIEW device_latest_state AS SELECT t.device_id,t.id AS event_id,t.event_time,t.received_at,t.latitude,t.longitude,t.speed_kph,t.satellites,t.ignition,t.voltage_mv FROM telemetry_events t WHERE t.id=(SELECT l.id FROM telemetry_events l WHERE l.device_id=t.device_id ORDER BY l.event_time DESC,l.received_at DESC,l.id DESC FETCH FIRST 1 ROW ONLY)");
        jdbc.execute("CREATE TABLE fuel_readings(id UUID PRIMARY KEY,device_id UUID,received_at TIMESTAMP,fuel_level_pct DOUBLE,fuel_liters DOUBLE,event_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE users(id UUID PRIMARY KEY,organisation_id UUID,enabled BOOLEAN,score_total DOUBLE,total_trips_scored INT)");
        jdbc.execute("CREATE TABLE roles(id UUID PRIMARY KEY,name VARCHAR(32))");jdbc.execute("CREATE TABLE user_roles(user_id UUID,role_id UUID)");
        jdbc.execute("CREATE TABLE device_alerts(id UUID PRIMARY KEY,device_id UUID,message VARCHAR(120),alert_type VARCHAR(32),alert_time TIMESTAMP,acknowledged BOOLEAN)");
        when(resolver.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,true,Set.of(own)));
        when(accounts.existsById(own)).thenReturn(true);
        when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("TENANT_ADMIN"),0,Map.of("control","READ","fuel","READ","video","READ"))));
        service=new DashboardSnapshotService(new NamedParameterJdbcTemplate(jdbc),new DeviceScope(resolver,accounts,mock(AccountTree.class)),access);
    }
    UUID vehicle(UUID org,String type,UUID gateway){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,organisation_id,owner_user_id,device_type,gateway_device_id) VALUES(?,?,?,?,?)",id,org,null,type,gateway);licence(id,org,gateway);return id;}
    void report(UUID id,int age,double speed,boolean ignition){var at=Timestamp.from(Instant.now().minusSeconds(age));jdbc.update("INSERT INTO telemetry_events(id,device_id,received_at,speed_kph,voltage_mv,ignition,event_time) VALUES(?,?,?,?,?,?,?)",UUID.randomUUID(),id,at,speed,12000,ignition,at);}

    void licence(UUID id,UUID account,UUID gateway){
        if(gateway!=null)return;
        var pack=UUID.randomUUID();jdbc.update("INSERT INTO licence_packs VALUES(?,?,'ADVANCED_AI',false)",pack,account);
        jdbc.update("INSERT INTO licence_slots VALUES(?,?,?,?)",UUID.randomUUID(),pack,id,Timestamp.from(Instant.now().plusSeconds(86400)));
    }
    @Test void aggregatesOnlyPermittedFleetUsingLatestReportAndHonestMissingValues(){
        var moving=vehicle(own,"tracker",null);var stopped=vehicle(own,"tracker",null);vehicle(own,"tracker",null);
        report(moving,60,30,true);report(moving,300,0,false);report(stopped,60,0,false);
        var sensor=vehicle(own,"fuel sensor",moving);vehicle(own,"dashcam",moving);
        jdbc.update("UPDATE devices SET tank_capacity_liters=250 WHERE id=?",sensor);
        jdbc.update("INSERT INTO fuel_readings(id,device_id,received_at,fuel_level_pct,fuel_liters) VALUES(?,?,?,?,?)",UUID.randomUUID(),sensor,Timestamp.from(Instant.now()),10,25);
        var other=vehicle(foreign,"tracker",null);report(other,10,100,true);
        jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?,?,?)",UUID.randomUUID(),other,"Foreign fixture","OVERSPEED",Timestamp.from(Instant.now()),false);
        var result=service.snapshot(null);
        assertEquals(3,result.fleet().total());assertEquals(1,result.fleet().motion().moving());assertEquals(1,result.fleet().motion().stopped());
        assertEquals(1,result.fleet().motion().inactive());assertEquals(15d,result.fleet().averageSpeedKph());
        assertEquals(2,result.fleet().online());assertEquals(0,result.fleet().onlineNoGps());
        jdbc.update("UPDATE telemetry_events SET satellites=0 WHERE device_id=?",stopped);
        assertEquals(1,service.snapshot(null).fleet().onlineNoGps(),"fresh report without a fix counts as online without GPS");
        jdbc.update("UPDATE telemetry_events SET satellites=0 WHERE device_id=?",other);
        assertEquals(1,service.snapshot(null).fleet().onlineNoGps(),"foreign vehicles never count");
        assertEquals(25d,result.fuel().totalLitres());assertEquals(1,result.fuel().lowFuel());assertEquals(1L,result.cameras());
        assertEquals(0,result.openAlerts());assertTrue(result.recentActivity().isEmpty());
    }
    @Test void invalidSelectionIsRejectedAndEmptySelectionNeverMeansAll(){
        vehicle(own,"tracker",null);assertThrows(AccessDeniedException.class,()->service.snapshot(List.of(foreign)));
        assertEquals(0,service.snapshot(List.of()).fleet().total());assertNull(service.snapshot(List.of()).fleet().averageSpeedKph());
    }
    @Test void licenceRevocationImmediatelyHidesOperationalDataWithoutRemovingInventory(){
        var id=vehicle(own,"tracker",null);report(id,30,60,true);vehicle(own,"dashcam",id);
        jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?,?,?)",UUID.randomUUID(),id,"Fixture alert","OVERSPEED",Timestamp.from(Instant.now()),false);
        assertEquals(1,service.snapshot(null).fleet().reporting());assertEquals(1L,service.snapshot(null).cameras());
        jdbc.update("UPDATE licence_packs SET revoked=true");
        var result=service.snapshot(null);assertEquals(1,result.fleet().total());assertEquals(0,result.fleet().reporting());
        assertNull(result.fleet().averageSpeedKph());assertEquals(0L,result.cameras());assertEquals(0,result.openAlerts());assertTrue(result.recentActivity().isEmpty());
    }
    @Test void featureDowngradeAlsoHidesSpecialisedAlertText(){
        var id=vehicle(own,"tracker",null);
        for(String type:List.of("OVERSPEED","LOW_FUEL","DASHCAM_ALERT"))jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?,?,?)",UUID.randomUUID(),id,"Fixture alert",type,Timestamp.from(Instant.now()),false);
        assertEquals(3,service.snapshot(null).openAlerts());
        jdbc.update("UPDATE licence_packs SET plan='BASIC_AI'");
        var result=service.snapshot(null);assertEquals(1,result.openAlerts());assertEquals("OVERSPEED",result.recentActivity().get(0).type());
    }
    @Test void inactiveAncestorAndExpiredSeatCannotContributeMeasurements(){
        var id=vehicle(own,"tracker",null);report(id,30,60,true);
        jdbc.update("UPDATE licence_slots SET expires_at=?",Timestamp.from(Instant.now().minusSeconds(1)));
        assertEquals(0,service.snapshot(null).fleet().reporting());
        jdbc.update("UPDATE licence_slots SET expires_at=?",Timestamp.from(Instant.now().plusSeconds(3600)));
        jdbc.update("UPDATE organisations SET parent_id=? WHERE id=?",foreign,own);
        jdbc.update("UPDATE organisations SET status='suspended' WHERE id=?",foreign);
        assertEquals(0,service.snapshot(null).fleet().reporting());
    }
    @Test void multipleTanksAreSummedAndMissingTankPreventsPartialFleetTotal(){
        var truck=vehicle(own,"tracker",null);var first=vehicle(own,"fuel sensor",truck);var second=vehicle(own,"fuel sensor",truck);
        jdbc.update("UPDATE devices SET tank_capacity_liters=100 WHERE id IN (?,?)",first,second);
        jdbc.update("INSERT INTO fuel_readings(id,device_id,received_at,fuel_level_pct,fuel_liters) VALUES(?,?,?,?,?)",UUID.randomUUID(),first,Timestamp.from(Instant.now()),20,20);
        assertNull(service.snapshot(null).fuel().totalLitres());
        assertEquals(0,service.snapshot(null).fuel().vehicles());
        jdbc.update("INSERT INTO fuel_readings(id,device_id,received_at,fuel_level_pct,fuel_liters) VALUES(?,?,?,?,?)",UUID.randomUUID(),second,Timestamp.from(Instant.now()),80,80);
        var result=service.snapshot(null).fuel();assertEquals(100d,result.totalLitres());assertEquals(50d,result.averagePercent());assertEquals(1,result.vehicles());
    }
    @Test void restrictedModulesDoNotReturnFuelOrCameraData(){
        when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("VIEWER"),0,Map.of("control","READ"))));
        var result=service.snapshot(null);assertNull(result.fuel());assertNull(result.cameras());
    }
    @Test void activityPayloadIsBoundedAndTotalIsNotCappedToThePayload(){
        var id=vehicle(own,"tracker",null);
        for(int i=0;i<31;i++)jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?,?,?)",UUID.randomUUID(),id,"Fixture alert","OVERSPEED",Timestamp.from(Instant.now()),false);
        var result=service.snapshot(List.of(own));assertEquals(31,result.openAlerts());assertEquals(24,result.recentActivity().size());
    }

    @Test void snapshotsAreReusedBrieflyButPermissionChangesTakeEffectImmediately(){
        var clock=new java.time.Clock(){long millis=1_000_000;
            public java.time.ZoneId getZone(){return java.time.ZoneOffset.UTC;}public java.time.Clock withZone(java.time.ZoneId z){return this;}
            public Instant instant(){return Instant.ofEpochMilli(millis);}};
        var cached=new DashboardSnapshotService(new NamedParameterJdbcTemplate(jdbc),new DeviceScope(resolver,accounts,mock(AccountTree.class)),access,java.time.Duration.ofSeconds(10),clock);
        vehicle(own,"tracker",null);
        var first=cached.snapshot(null);assertEquals(1,first.fleet().total());
        vehicle(own,"tracker",null);
        assertSame(first,cached.snapshot(null),"Within the cache period the same snapshot is served");
        assertEquals(2,cached.snapshot(List.of(own)).fleet().total(),"A different selection is computed separately");
        when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("TENANT_ADMIN"),0,Map.of("control","READ"))));
        var narrowed=cached.snapshot(null);assertNull(narrowed.fuel(),"Changed permissions are never served from the cache");assertEquals(2,narrowed.fleet().total());
        when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("TENANT_ADMIN"),1,Map.of("control","NONE"))));
        assertThrows(AccessDeniedException.class,()->cached.snapshot(null),"Revoked access is refused even while a snapshot is cached");
        when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("TENANT_ADMIN"),0,Map.of("control","READ","fuel","READ","video","READ"))));
        clock.millis+=10_000;vehicle(own,"tracker",null);
        assertEquals(3,cached.snapshot(null).fleet().total(),"After the period the snapshot is recomputed");
    }
}
