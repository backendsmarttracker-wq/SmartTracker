package com.trackpro.service;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class HubOverviewServiceTest {
    final DeviceScope devices=mock(DeviceScope.class);final AccountScopeResolver accounts=mock(AccountScopeResolver.class);final com.trackpro.repository.OrganisationRepository organisations=mock(com.trackpro.repository.OrganisationRepository.class);final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    JdbcTemplate jdbc;HubOverviewService service;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:hub_overview_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,name VARCHAR(120),vehicle_plate VARCHAR(32),imei VARCHAR(32),device_type VARCHAR(32),status VARCHAR(32),activation_status VARCHAR(32),gateway_device_id UUID,organisation_id UUID,owner_user_id UUID,created_at TIMESTAMP,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");jdbc.execute("CREATE TABLE device_user_assignments(device_id UUID,user_id UUID)");jdbc.execute("CREATE TABLE device_account_links(device_id UUID,organisation_id UUID)");
        jdbc.execute("CREATE TABLE maintenance_records(id UUID PRIMARY KEY,organisation_id UUID,created_by UUID,task VARCHAR(200),status VARCHAR(32),due_date DATE,created_at TIMESTAMP)");
        when(devices.resolve(null)).thenReturn(new DeviceScope.Selection(actor,false,false,Set.of(own)));when(devices.resolve(List.of())).thenReturn(new DeviceScope.Selection(actor,false,false,Set.of()));
        when(accounts.resolve(PlatformCapability.ACCOUNT_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,false,Set.of(own)));
        when(organisations.existsById(own)).thenReturn(true);service=new HubOverviewService(new NamedParameterJdbcTemplate(jdbc),devices,accounts,organisations);
    }
    void device(UUID account,String kind,boolean linked){jdbc.update("INSERT INTO devices(id,name,vehicle_plate,imei,device_type,status,activation_status,gateway_device_id,organisation_id,owner_user_id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),"Verification",null,"990000000000001",kind,"Assigned","UNACTIVATED",linked?UUID.randomUUID():null,account,actor,Timestamp.from(Instant.now()));}
    @Test void totalsCoverMoreThanThePreviewAndRemainScoped(){
        for(int i=0;i<125;i++)device(own,"Tracker",false);for(int i=0;i<9;i++)device(foreign,"Tracker",false);
        var result=service.get("control",null);assertEquals(125,result.metrics().get(0).value());assertEquals(125,result.metrics().get(2).value());assertEquals(6,result.recent().size());assertEquals(6,result.attention().size());assertEquals(0,service.get("control",List.of()).metrics().get(0).value());
    }
    @Test void cameraMetadataDoesNotPretendRegistrationMeansStreaming(){device(own,"Dashcam",true);device(own,"Dashcam",false);device(foreign,"Dashcam",false);device(own,"Tracker",false);var result=service.get("video",null);assertEquals(2,result.metrics().get(0).value());assertEquals(1,result.metrics().get(1).value());assertEquals(1,result.metrics().get(2).value());assertTrue(result.metrics().stream().noneMatch(metric->metric.label().contains("Streaming")));}
    @Test void workOrderStatesAndOverdueCountsAreRealAggregates(){
        var yesterday=java.sql.Date.valueOf(LocalDate.now(ZoneOffset.UTC).minusDays(1));
        for(int i=0;i<120;i++)jdbc.update("INSERT INTO maintenance_records VALUES(?,?,?,?,?,?,?)",UUID.randomUUID(),own,actor,"Inspection "+i,i<20?"COMPLETED":"PENDING",yesterday,Timestamp.from(Instant.now()));
        jdbc.update("INSERT INTO maintenance_records VALUES(?,?,?,?,?,?,?)",UUID.randomUUID(),foreign,actor,"Foreign","PENDING",yesterday,Timestamp.from(Instant.now()));
        var result=service.get("maintenance",null);assertEquals(List.of(120L,100L,100L),result.metrics().stream().map(HubOverviewService.Metric::value).toList());assertEquals(6,result.recent().size());assertEquals(6,result.attention().size());assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.get("maintenance",List.of(foreign)));assertEquals(0,service.get("maintenance",List.of()).metrics().get(0).value());
    }
}
