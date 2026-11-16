package com.trackpro.ai;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class FleetToolDataTest {
    final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);final FuelReadingRepository fuel=mock(FuelReadingRepository.class);final FleetReadScope read=mock(FleetReadScope.class);final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    final FleetToolRegistry tools=new FleetToolRegistry(mock(DeviceRepository.class),telemetry,mock(DeviceAlertRepository.class),mock(TripRepository.class),fuel,mock(MaintenanceRepository.class),mock(UserRepository.class),mapper,mock(FleetAiCapabilityCatalog.class),read,mock(MaintenanceWorkspaceService.class));
    final UUID account=UUID.randomUUID();final DeviceEntity vehicle=device("Vehicle A");
    DeviceEntity device(String name){var value=new DeviceEntity();value.setId(UUID.randomUUID());value.setName(name);var org=new OrganisationEntity();org.setId(account);value.setOrganisation(org);return value;}
    FleetToolRegistry.FleetScope scope(){return new FleetToolRegistry.FleetScope(UUID.randomUUID(),account,"Fixture",List.of(vehicle));}
    FuelReading reading(DeviceEntity sensor,double liters){var value=new FuelReading();value.setDevice(sensor);value.setFuelLiters(liters);value.setEventTime(Instant.now());return value;}
    @Test void fleetSummaryBatchesLatestReportsAndKeepsMissingTelemetryOffline()throws Exception{
        var second=device("Vehicle B");var event=new TelemetryEvent();event.setDevice(vehicle);event.setReceivedAt(Instant.now());event.setSpeedKph(30d);event.setIgnition(true);
        when(telemetry.findLatestReportsForDevices(List.of(vehicle.getId(),second.getId()))).thenReturn(List.of(event));
        var scope=new FleetToolRegistry.FleetScope(UUID.randomUUID(),account,"Fixture",List.of(vehicle,second));var json=mapper.readTree(tools.execute("fleet_summary",Map.of(),scope).json());assertEquals(2,json.path("total").asInt());assertEquals(1,json.path("moving").asInt());assertEquals(1,json.path("offline").asInt());verify(telemetry,never()).findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(any());
    }
    @Test void fuelSummaryUsesAttachedSensorsAndDoesNotInventMissingTankTotals()throws Exception{
        var first=device("Tank A");var second=device("Tank B");first.setGatewayDevice(vehicle);second.setGatewayDevice(vehicle);first.setTankCapacityLiters(100d);second.setTankCapacityLiters(100d);
        when(read.devices(null,"fuel","sensors")).thenReturn(List.of(first,second));when(fuel.latestSensors(List.of(first.getId(),second.getId()))).thenReturn(List.of(reading(first,75),reading(second,50)),List.of(reading(first,75)));
        var complete=mapper.readTree(tools.execute("fuel_level",Map.of("vehicle",vehicle.getName()),scope()).json()).path("latestReadings").get(0);assertEquals(125,complete.path("fuelLiters").asDouble());assertEquals(62.5,complete.path("fuelLevelPct").asDouble());
        var partial=mapper.readTree(tools.execute("fuel_level",Map.of("vehicle",vehicle.getName()),scope()).json()).path("latestReadings").get(0);assertTrue(partial.path("fuelLiters").isNull());assertEquals("INCOMPLETE",partial.path("status").asText());verify(fuel,never()).findTopByDeviceIdOrderByEventTimeDesc(vehicle.getId());
    }
}
