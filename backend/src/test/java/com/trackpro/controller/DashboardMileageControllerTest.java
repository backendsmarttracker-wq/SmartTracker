package com.trackpro.controller;

import com.trackpro.service.DashboardMileageService;
import com.trackpro.security.*;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.exception.*;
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

class DashboardMileageControllerTest {
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    final AccountScopeResolver resolver=mock(AccountScopeResolver.class);
    final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final Instant from=Instant.parse("2026-11-10T00:00:00Z"),to=from.plusSeconds(86400);
    JdbcTemplate jdbc;DashboardMileageController controller;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:mileage_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,owner_user_id UUID,name VARCHAR(120),vehicle_plate VARCHAR(32),device_type VARCHAR(32),gateway_device_id UUID,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE device_user_assignments(device_id UUID,user_id UUID)");jdbc.execute("CREATE TABLE device_account_links(device_id UUID,organisation_id UUID)");
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY,parent_id UUID,status VARCHAR(32),trial_expires_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE licence_policies(organisation_id UUID PRIMARY KEY,grace_days INT DEFAULT 0,auto_renew BOOLEAN DEFAULT false,lead_days INT DEFAULT 0,authorised_by UUID,token_version BIGINT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE licence_packs(id UUID PRIMARY KEY,organisation_id UUID,plan VARCHAR(32),revoked BOOLEAN)");
        jdbc.execute("CREATE TABLE licence_slots(id UUID PRIMARY KEY,pack_id UUID,device_id UUID,expires_at TIMESTAMP)");
        for(var account:List.of(own,foreign))jdbc.update("INSERT INTO organisations(id,parent_id,status) VALUES(?,NULL,'active')",account);

        jdbc.execute("CREATE TABLE telemetry_events(id UUID PRIMARY KEY,device_id UUID,odometer_m BIGINT,event_time TIMESTAMP,received_at TIMESTAMP,latitude DOUBLE PRECISION,longitude DOUBLE PRECISION,speed_kph DOUBLE PRECISION,gps_fix BOOLEAN)");
        jdbc.execute("CREATE TABLE trips(id UUID PRIMARY KEY,device_id UUID,started_at TIMESTAMP)");
        when(resolver.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,true,Set.of(own)));
        when(accounts.existsById(own)).thenReturn(true);
        controller=new DashboardMileageController(new DashboardMileageService(new NamedParameterJdbcTemplate(jdbc),new DeviceScope(resolver,accounts,mock(AccountTree.class))));
    }
    UUID vehicle(UUID organisation,String plate,String type){var id=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,organisation_id,owner_user_id,name,vehicle_plate,device_type,gateway_device_id) VALUES(?,?,NULL,?,?,?,NULL)",id,organisation,plate,plate,type);licence(id,organisation,null);return id;}
    void sample(UUID id,long odometer,int offset){jdbc.update("INSERT INTO telemetry_events(id,device_id,odometer_m,event_time,received_at) VALUES(?,?,?,?,?)",UUID.randomUUID(),id,odometer,Timestamp.from(from.plusSeconds(offset)),Timestamp.from(from.plusSeconds(offset)));}
    void fix(UUID id,double lat,double lng,double speed,int offset,boolean valid){jdbc.update("INSERT INTO telemetry_events(id,device_id,event_time,received_at,latitude,longitude,speed_kph,gps_fix) VALUES(?,?,?,?,?,?,?,?)",UUID.randomUUID(),id,Timestamp.from(from.plusSeconds(offset)),Timestamp.from(from.plusSeconds(offset)),lat,lng,speed,valid);}

    @Test void gpsFallbackCountsDrivingButNotParkedDriftInvalidFixesOrImpossibleJumps(){
        var driving=vehicle(own,"DRIVING","tracker");
        fix(driving,6.5,3.3,40,60,true);fix(driving,6.51,3.3,40,180,true);
        fix(driving,0,0,40,200,true);fix(driving,40,40,40,210,false);
        var parked=vehicle(own,"PARKED","tracker");
        fix(parked,6.5,3.3,0,60,true);fix(parked,6.50005,3.3,0,180,true);
        var jump=vehicle(own,"JUMP","tracker");
        fix(jump,6.5,3.3,40,60,true);fix(jump,7.5,3.3,40,61,true);
        var rows=controller.mileage(from,to,null,0,50,"").getContent();
        var distance=rows.stream().filter(row->row.deviceId().equals(driving)).findFirst().orElseThrow();
        assertEquals(1.112,distance.distanceKm(),0.002);assertEquals(2,distance.samples());
        assertTrue(rows.stream().filter(row->!row.deviceId().equals(driving)).allMatch(row->row.distanceKm()==0));
        sample(driving,1000,60);sample(driving,3000,180);
        assertEquals(2d,controller.mileage(from,to,null,0,50,"DRIVING").getContent().get(0).distanceKm());
    }

    void licence(UUID id,UUID account,UUID gateway){
        if(gateway!=null)return;
        var pack=UUID.randomUUID();jdbc.update("INSERT INTO licence_packs VALUES(?,?,'ADVANCED_AI',false)",pack,account);
        jdbc.update("INSERT INTO licence_slots VALUES(?,?,?,?)",UUID.randomUUID(),pack,id,Timestamp.from(Instant.now().plusSeconds(86400)));
    }
    @Test void rejectsInvalidPeriodsAndAnonymousScope(){
        assertThrows(BadRequestException.class,()->controller.mileage(to,from,null,0,50,""));
        assertThrows(BadRequestException.class,()->controller.mileage(from,from.plusSeconds(32L*86400),null,0,50,""));
        when(resolver.resolve(PlatformCapability.DEVICE_READ)).thenThrow(new UnauthorizedException("Authentication required"));
        assertThrows(UnauthorizedException.class,()->controller.mileage(from,to,null,0,50,""));
    }
    @Test void foreignSelectionIsRejectedAndForeignRecordsNeverEnterTheAggregate(){
        vehicle(own,"OWN 001","tracker");vehicle(foreign,"FOREIGN 001","tracker");
        assertThrows(AccessDeniedException.class,()->controller.mileage(from,to,List.of(foreign),0,50,""));
        assertEquals(1,controller.mileage(from,to,null,0,50,"").getTotalElements());assertEquals(0,controller.mileage(from,to,List.of(),0,50,"").getTotalElements());
    }
    @Test void sumsPositiveIncrementsAndKeepsMissingSamplesDistinctFromZero(){
        UUID one=vehicle(own,"SMK 589 LA","tracker"),two=vehicle(own,"MUS 236 FY","tracker"),zero=vehicle(own,"ZERO 001","tracker");vehicle(own,"SENSOR 001","fuel sensor");
        sample(one,1000,100);sample(one,175000,200);sample(one,500,300);sample(one,1500,400);
        sample(one,999999,-1);sample(one,999999,86400);sample(two,100,100);sample(zero,1000,100);sample(zero,1000,200);
        jdbc.update("INSERT INTO trips VALUES(?,?,?)",UUID.randomUUID(),one,Timestamp.from(from.plusSeconds(100)));
        var rows=controller.mileage(from,to,null,0,50,"").getContent();assertEquals(3,rows.size());assertEquals(175d,rows.get(0).distanceKm());assertEquals(1,rows.get(0).tripCount());
        assertEquals(0d,rows.get(1).distanceKm());assertNull(rows.get(2).distanceKm());assertEquals(1,rows.get(2).samples());
    }
    @Test void serverSearchAndBoundedPagesDoNotDependOnTheFirstDirectoryPage(){
        for(int i=0;i<125;i++)vehicle(own,String.format("TEST %03d",i),"tracker");
        var first=controller.mileage(from,to,null,0,50,"");assertEquals(125,first.getTotalElements());assertEquals(50,first.getNumberOfElements());
        assertEquals(25,controller.mileage(from,to,null,2,50,"").getNumberOfElements());assertEquals(1,controller.mileage(from,to,null,0,50,"TEST 124").getTotalElements());
        assertThrows(BadRequestException.class,()->controller.mileage(from,to,null,0,101,""));
    }
    @Test void revokedLicenceRemovesMileageAndItsCount(){
        var id=vehicle(own,"OWN 001","tracker");sample(id,1000,100);sample(id,2000,200);
        assertEquals(1,controller.mileage(from,to,null,0,50,"").getTotalElements());
        jdbc.update("UPDATE licence_packs SET revoked=true");
        assertEquals(0,controller.mileage(from,to,null,0,50,"").getTotalElements());
    }
}
