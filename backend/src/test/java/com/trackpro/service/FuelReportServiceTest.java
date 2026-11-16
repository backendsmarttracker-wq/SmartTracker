package com.trackpro.service;

import com.trackpro.model.DeviceEntity;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class FuelReportServiceTest {
    private final DeviceRepository devices=mock(DeviceRepository.class);
    private final UserRepository users=mock(UserRepository.class);
    private final FuelAnalyticsRepository fuel=mock(FuelAnalyticsRepository.class);
    private final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    private final TripRepository trips=mock(TripRepository.class);
    private final FleetReadScope scope=mock(FleetReadScope.class);
    private final FuelReportService service=new FuelReportService(scope,fuel,telemetry,trips);
    private final UUID userId=UUID.randomUUID(),orgId=UUID.randomUUID();
    private final Instant from=Instant.parse("2026-11-10T00:00:00Z"),to=from.plusSeconds(3600);
    private DeviceEntity vehicle,sensor,second;
    @BeforeEach void prepare(){
        var principal=new TrackProUserPrincipal(userId,"user@example.test","",true,List.of("USER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
        var org=new OrganisationEntity();org.setId(orgId);var user=new UserEntity();user.setId(userId);user.setOrganisation(org);
        when(users.findById(userId)).thenReturn(Optional.of(user));
        vehicle=new DeviceEntity();vehicle.setId(UUID.randomUUID());vehicle.setOrganisation(org);vehicle.setVehiclePlate("SMK 589 LA");
        sensor=sensor(org);second=sensor(org);
        when(scope.devices(null,"fuel","sensors")).thenReturn(List.of(sensor,second));
        when(telemetry.aggregateMileage(anyList(),any(),any())).thenReturn(List.of());
    }
    private DeviceEntity sensor(OrganisationEntity org){var item=new DeviceEntity();item.setId(UUID.randomUUID());item.setDeviceType("Fuel Sensor");item.setOrganisation(org);item.setGatewayDevice(vehicle);item.setTankCapacityLiters(100d);return item;}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void missingTankKeepsFullVehicleTotalsUnavailable(){
        when(fuel.summaries(anyList(),eq(from),eq(to))).thenReturn(List.of(new FuelAnalyticsRepository.Summary(sensor.getId(),2,80d,75d,0,0)));
        var rows=service.rows("fuel-forecast",from,to,null);assertEquals(1,rows.size());
        assertNull(rows.get(0).get("usedLiters"));assertNull(rows.get(0).get("lastLiters"));assertNull(rows.get(0).get("rangeKm"));assertEquals("INCOMPLETE",rows.get(0).get("status"));
    }
    @Test void tenantFilterCannotIncludeForeignDevices(){
        assertTrue(service.rows("fuel-refuels",from,to,List.of(UUID.randomUUID())).isEmpty());verifyNoInteractions(fuel,telemetry,trips);
    }
    @Test void completeTankReadingsAreCombinedWithoutInventingDistance(){
        when(fuel.summaries(anyList(),eq(from),eq(to))).thenReturn(List.of(new FuelAnalyticsRepository.Summary(sensor.getId(),2,80d,75d,0,0),new FuelAnalyticsRepository.Summary(second.getId(),2,50d,40d,0,0)));
        var row=service.rows("fuel-consumption",from,to,null).get(0);assertEquals(15d,row.get("usedLiters"));assertEquals(115d,row.get("lastLiters"));assertNull(row.get("distanceKm"));assertNull(row.get("litersPer100Km"));
    }
}
