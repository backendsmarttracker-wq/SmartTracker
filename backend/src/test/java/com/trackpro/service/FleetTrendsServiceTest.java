package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FleetTrendsServiceTest {
    /** 13:00 in Lagos (UTC+1). */
    final Instant now=Instant.parse("2026-11-10T12:00:00Z");
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    final AccountScopeResolver resolver=mock(AccountScopeResolver.class);
    final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final WorkspaceAccessService access=mock(WorkspaceAccessService.class);
    JdbcTemplate jdbc;FleetTrendsService service;

    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:trends_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,owner_user_id UUID,name VARCHAR(120),vehicle_plate VARCHAR(32),device_type VARCHAR(32),gateway_device_id UUID,data_visible_from TIMESTAMP WITH TIME ZONE,archived_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE device_user_assignments(device_id UUID,user_id UUID)");jdbc.execute("CREATE TABLE device_account_links(device_id UUID,organisation_id UUID)");
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY,parent_id UUID,status VARCHAR(32),trial_expires_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE licence_policies(organisation_id UUID PRIMARY KEY,grace_days INT DEFAULT 0,auto_renew BOOLEAN DEFAULT false,lead_days INT DEFAULT 0,authorised_by UUID,token_version BIGINT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE licence_packs(id UUID PRIMARY KEY,organisation_id UUID,plan VARCHAR(32),revoked BOOLEAN)");
        jdbc.execute("CREATE TABLE licence_slots(id UUID PRIMARY KEY,pack_id UUID,device_id UUID,expires_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE telemetry_events(id UUID PRIMARY KEY,device_id UUID,odometer_m BIGINT,event_time TIMESTAMP WITH TIME ZONE,received_at TIMESTAMP WITH TIME ZONE,latitude DOUBLE PRECISION,longitude DOUBLE PRECISION,speed_kph DOUBLE PRECISION,gps_fix BOOLEAN)");
        jdbc.execute("CREATE TABLE trips(id UUID PRIMARY KEY,device_id UUID,started_at TIMESTAMP WITH TIME ZONE,ended_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE device_alerts(id UUID PRIMARY KEY,device_id UUID,alert_type VARCHAR(64),alert_time TIMESTAMP WITH TIME ZONE)");
        for(var account:List.of(own,foreign))jdbc.update("INSERT INTO organisations(id,parent_id,status) VALUES(?,NULL,'active')",account);
        when(resolver.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,true,Set.of(own)));
        when(accounts.existsById(own)).thenReturn(true);
        permissions(Map.of("control","READ","video","READ"));
        service=new FleetTrendsService(new NamedParameterJdbcTemplate(jdbc),new DeviceScope(resolver,accounts,mock(AccountTree.class)),access,Clock.fixed(now,ZoneOffset.UTC));
    }
    void permissions(Map<String,String> modules){when(access.snapshot(actor)).thenReturn(Optional.of(new WorkspaceAccessService.Snapshot(actor,"fixture@example.test",List.of("TENANT_ADMIN"),0,modules)));}
    UUID vehicle(UUID account){
        var id=UUID.randomUUID();var pack=UUID.randomUUID();
        jdbc.update("INSERT INTO devices(id,organisation_id,name,device_type) VALUES(?,?,'Vehicle','tracker')",id,account);
        jdbc.update("INSERT INTO licence_packs VALUES(?,?,'ADVANCED_AI',false)",pack,account);
        jdbc.update("INSERT INTO licence_slots VALUES(?,?,?,?)",UUID.randomUUID(),pack,id,Timestamp.from(now.plusSeconds(86400)));
        return id;
    }
    static Timestamp at(String time){return Timestamp.from(Instant.parse(time));}
    void odometer(UUID id,long metres,String time){jdbc.update("INSERT INTO telemetry_events(id,device_id,odometer_m,event_time,received_at) VALUES(?,?,?,?,?)",UUID.randomUUID(),id,metres,at(time),at(time));}
    void fix(UUID id,double latitude,String time){jdbc.update("INSERT INTO telemetry_events(id,device_id,latitude,longitude,speed_kph,gps_fix,event_time,received_at) VALUES(?,?,?,3.3,40,true,?,?)",UUID.randomUUID(),id,latitude,at(time),at(time));}
    void trip(UUID id,String start,String end){jdbc.update("INSERT INTO trips VALUES(?,?,?,?)",UUID.randomUUID(),id,at(start),end==null?null:at(end));}
    void alert(UUID id,String type,String time){jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?)",UUID.randomUUID(),id,type,at(time));}

    @Test void splitsDistanceByTripAndLocalDay(){
        var id=vehicle(own);
        odometer(id,1000,"2026-11-09T08:00:00Z");
        odometer(id,3000,"2026-11-09T09:00:00Z");   // Trip starts here: the stretch before it is off trip.
        odometer(id,8000,"2026-11-09T09:30:00Z");
        odometer(id,9000,"2026-11-09T10:00:00Z");   // Ends with the trip.
        odometer(id,9500,"2026-11-09T11:00:00Z");
        odometer(id,10500,"2026-11-09T23:30:00Z");  // Already 10 November in Lagos.
        trip(id,"2026-11-09T09:00:00Z","2026-11-09T10:00:00Z");
        var days=service.trends(2,"Africa/Lagos",null).days();
        assertEquals(List.of(LocalDate.parse("2026-11-09"),LocalDate.parse("2026-11-10")),days.stream().map(FleetTrendsService.Day::date).toList());
        assertEquals(6d,days.get(0).onTripKm());assertEquals(2.5,days.get(0).offTripKm());assertEquals(1,days.get(0).trips());
        assertEquals(0d,days.get(1).onTripKm());assertEquals(1d,days.get(1).offTripKm());
    }
    @Test void anOpenTripRunsUntilNowAndFixesReplaceAMissingOdometer(){
        var id=vehicle(own);
        trip(id,"2026-11-10T08:00:00Z",null);
        fix(id,6.50,"2026-11-10T09:00:00Z");fix(id,6.51,"2026-11-10T09:02:00Z");
        var day=service.trends(1,"UTC",null).days().get(0);
        assertEquals(1.11,day.onTripKm(),0.01);assertEquals(0d,day.offTripKm());
    }
    @Test void aTripStartedLongBeforeThePeriodStillCountsAsOnTrip(){
        var id=vehicle(own);
        trip(id,"2026-10-01T08:00:00Z",null);
        odometer(id,1000,"2026-11-10T09:00:00Z");odometer(id,4000,"2026-11-10T10:00:00Z");
        var day=service.trends(1,"UTC",null).days().get(0);
        assertEquals(3d,day.onTripKm());assertEquals(0d,day.offTripKm());assertEquals(0,day.trips(),"It did not start in this period");
    }
    @Test void countsDrivingEventsOnlyAndHidesVideoWithoutPermission(){
        var id=vehicle(own);
        alert(id,"OVERSPEED","2026-11-10T09:00:00Z");alert(id,"IDLE_EXCEEDED","2026-11-10T09:00:00Z");alert(id,"IDLE_EXCEEDED","2026-11-09T09:00:00Z");
        alert(id,"IGNITION_ON","2026-11-10T09:00:00Z");alert(id,"VIDEO_PHONE_USE","2026-11-10T10:00:00Z");
        var all=service.trends(2,"UTC",null);
        assertEquals(new FleetTrendsService.Incident("IDLE_EXCEEDED",2),all.incidents().get(0));
        assertEquals(3,all.incidents().size());assertEquals(3,all.days().get(1).incidents());
        permissions(Map.of("control","READ","video","NONE"));
        assertEquals(2,service.trends(2,"UTC",null).incidents().size(),"Changed permissions are never served from the cache");
    }
    @Test void otherAccountsNeverContributeAndNoInputIsNotZero(){
        var other=vehicle(foreign);odometer(other,0,"2026-11-10T08:00:00Z");odometer(other,9000,"2026-11-10T09:00:00Z");alert(other,"OVERSPEED","2026-11-10T09:00:00Z");
        var result=service.trends(1,"UTC",null);
        assertFalse(result.measured());assertEquals(0d,result.days().get(0).offTripKm());assertTrue(result.incidents().isEmpty());
        assertThrows(AccessDeniedException.class,()->service.trends(1,"UTC",List.of(foreign)));
    }
    @Test void rejectsUnboundedPeriodsAndUnknownZones(){
        assertThrows(BadRequestException.class,()->service.trends(0,"UTC",null));
        assertThrows(BadRequestException.class,()->service.trends(32,"UTC",null));
        assertThrows(BadRequestException.class,()->service.trends(7,"Mars/Base",null));
        permissions(Map.of("control","NONE"));
        assertThrows(AccessDeniedException.class,()->service.trends(7,"UTC",null));
    }
}
