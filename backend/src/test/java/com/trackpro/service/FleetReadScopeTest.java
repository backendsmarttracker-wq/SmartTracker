package com.trackpro.service;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.*;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.security.DeviceScope;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class FleetReadScopeTest {
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),foreign=UUID.randomUUID();
    final DeviceScope scopes=mock(DeviceScope.class);final DeviceRepository devices=mock(DeviceRepository.class);final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);
    final Map<UUID,DeviceEntity> entities=new HashMap<>();JdbcTemplate jdbc;FleetReadScope service;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:read_scope_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,owner_user_id UUID,device_type VARCHAR(40),gateway_device_id UUID,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");jdbc.execute("CREATE TABLE device_user_assignments(device_id UUID,user_id UUID)");jdbc.execute("CREATE TABLE device_account_links(device_id UUID,organisation_id UUID)");jdbc.execute("CREATE TABLE fuel_readings(id UUID PRIMARY KEY,device_id UUID)");
        when(scopes.resolve(null)).thenReturn(new DeviceScope.Selection(actor,false,false,Set.of(own)));when(scopes.resolve(List.of())).thenReturn(new DeviceScope.Selection(actor,false,false,Set.of()));
        when(devices.findScopedDirectoryRows(anyCollection(),anyBoolean(),anyBoolean(),any(),anyCollection())).thenAnswer(call->((Collection<UUID>)call.getArgument(0)).stream().map(entities::get).toList());
        service=new FleetReadScope(scopes,devices,licences,new NamedParameterJdbcTemplate(jdbc));
    }
    DeviceEntity device(UUID account,String kind){var id=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,organisation_id,owner_user_id,device_type,gateway_device_id) VALUES(?,?,NULL,?,NULL)",id,account,kind);var device=new DeviceEntity();device.setId(id);device.setDeviceType(kind);var org=new OrganisationEntity();org.setId(account);device.setOrganisation(org);entities.put(id,device);return device;}
    @Test void scopesAndEntitlementsFilterBeforeAnalyticsInputsAreReturned(){
        var allowed=device(own,"Fuel Sensor");device(own,"Fuel Sensor");device(foreign,"Fuel Sensor");device(own,"GPS");
        when(licences.permitted(anyCollection(),eq("fuel"))).thenReturn(Set.of(allowed.getId()));
        assertEquals(List.of(allowed.getId()),service.devices(null,"fuel","sensors").stream().map(DeviceEntity::getId).toList());assertTrue(service.devices(List.of(),"fuel","sensors").isEmpty());
    }
    @Test void rootAndLargeBatchesHaveNoEntitlementBypassAndOverflowIsExplicit(){
        when(scopes.resolve(null)).thenReturn(new DeviceScope.Selection(actor,true,false,Set.of()));for(int i=0;i<401;i++)device(own,"GPS");
        assertTrue(service.devices(null,"ai","vehicles").isEmpty());verify(licences,times(3)).permitted(anyCollection(),eq("ai"));
        for(int i=401;i<1001;i++)device(own,"GPS");assertThrows(com.trackpro.exception.BadRequestException.class,()->service.devices(null,"ai","vehicles"));
    }
    @Test void crossAccountGatewayCannotExposeAnotherAccountsVehicle(){
        var sensor=device(own,"Fuel Sensor");sensor.setGatewayDevice(device(foreign,"GPS"));when(licences.permitted(anyCollection(),eq("fuel"))).thenReturn(Set.of(sensor.getId()));assertTrue(service.devices(null,"fuel","sensors").isEmpty());
    }
    @Test void rowOverflowNeverBecomesASilentPartialReport(){assertThrows(com.trackpro.exception.BadRequestException.class,()->FleetReadScope.bounded(List.of(1,2,3),2));assertEquals(List.of(1,2),FleetReadScope.bounded(List.of(1,2),2));}
    @Test void cacheFingerprintChangesWhenModuleEntitlementChangesWithoutChangingVehicleIds(){var vehicle=device(own,"GPS");when(licences.permitted(List.of(vehicle.getId()),"fuel")).thenReturn(Set.of(vehicle.getId()),Set.of());assertNotEquals(service.entitlementKey(List.of(vehicle)),service.entitlementKey(List.of(vehicle)));}
}
