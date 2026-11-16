package com.trackpro.service;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class FuelSensorWorkspaceServiceTest {
    final DeviceDirectoryService directory=mock(DeviceDirectoryService.class);final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    JdbcTemplate jdbc;FuelSensorWorkspaceService service;final UUID account=UUID.randomUUID(),one=UUID.randomUUID(),two=UUID.randomUUID(),foreign=UUID.randomUUID();
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:fuel_workspace_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");jdbc.execute("CREATE TABLE fuel_readings(id UUID PRIMARY KEY,device_id UUID,event_time TIMESTAMP,received_at TIMESTAMP,fuel_level_pct DOUBLE,fuel_liters DOUBLE,temperature_c DOUBLE,tank_id VARCHAR(32),raw_level INT,sensor_battery_mv INT,sensor_mac VARCHAR(17))");
        for(var id:List.of(one,two,foreign))jdbc.update("INSERT INTO devices(id) VALUES(?)",id);
        service=new FuelSensorWorkspaceService(directory,licences,new NamedParameterJdbcTemplate(jdbc));
    }
    com.trackpro.dto.device.DeviceDto sensor(UUID id){var row=new DeviceEntity();row.setId(id);row.setName("Fuel sensor");row.setDeviceType("Fuel sensor");var org=new OrganisationEntity();org.setId(account);row.setOrganisation(org);return DeviceService.toDto(row);}
    void reading(UUID device,int minute,double level){var at=Instant.now().minusSeconds(minute*60L);jdbc.update("INSERT INTO fuel_readings(id,device_id,event_time,received_at,fuel_level_pct) VALUES(?,?,?,?,?)",UUID.randomUUID(),device,Timestamp.from(at),Timestamp.from(at),level);}
    @Test void latestBatchRetainsPaginationAndDoesNotLeakUnlicensedOrForeignReadings(){
        var page=PageRequest.of(0,25);when(directory.page(page,"",List.of(account),"sensors")).thenReturn(new PageImpl<>(List.of(sensor(one),sensor(two)),page,117));
        when(licences.permitted(List.of(one,two),"fuel")).thenReturn(Set.of(one));
        for(int minute=0;minute<1000;minute++)reading(one,minute,minute==0?71:9);
        reading(two,0,92);reading(foreign,0,85);
        var result=service.page(page,"",List.of(account));assertEquals(117,result.getTotalElements());assertEquals(2,result.getContent().size());
        assertEquals(71,result.getContent().get(0).reading().fuelLevelPct());assertEquals("Reporting",result.getContent().get(0).readingState());assertNull(result.getContent().get(1).reading());assertEquals("Unlicensed",result.getContent().get(1).readingState());
        verify(directory).page(page,"",List.of(account),"sensors");verify(licences).permitted(List.of(one,two),"fuel");
    }
    @Test void absentAndStaleReadingsHaveDistinctStates(){
        var page=PageRequest.of(0,25);when(directory.page(page,"",null,"sensors")).thenReturn(new PageImpl<>(List.of(sensor(one),sensor(two))));when(licences.permitted(List.of(one,two),"fuel")).thenReturn(Set.of(one,two));reading(two,30,42);
        var result=service.page(page,"",null);assertEquals("Not reported",result.getContent().get(0).readingState());assertEquals("Stale",result.getContent().get(1).readingState());
    }
}
