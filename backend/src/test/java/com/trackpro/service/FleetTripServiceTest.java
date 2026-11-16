package com.trackpro.service;

import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class FleetTripServiceTest {
    final DeviceRepository devices=mock(DeviceRepository.class);final UserRepository users=mock(UserRepository.class);final TripRepository trips=mock(TripRepository.class);final TelemetryEventRepository telemetry=mock(TelemetryEventRepository.class);
    final FleetReadScope scope=mock(FleetReadScope.class);
    final FleetTripService service=new FleetTripService(scope,trips,telemetry);
    final UUID userId=UUID.randomUUID(),orgId=UUID.randomUUID();final Instant from=Instant.parse("2026-11-10T00:00:00Z"),to=from.plusSeconds(86400);
    DeviceEntity device;UserEntity user;
    @BeforeEach void prepare(){var principal=new TrackProUserPrincipal(userId,"qa@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));user=new UserEntity();user.setId(userId);user.setDisplayName("Driver");var org=new OrganisationEntity();org.setId(orgId);user.setOrganisation(org);when(users.findById(userId)).thenReturn(Optional.of(user));device=new DeviceEntity();device.setId(UUID.randomUUID());device.setOrganisation(org);device.setVehiclePlate("SMK 589 LA");when(scope.devices(isNull(),eq("history"),eq("vehicles"))).thenReturn(List.of(device));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    FleetTripService.Filter filter(String group,double minimum,List<UUID> orgs,UUID id){return new FleetTripService.Filter(from,to,orgs,id,"","",minimum,0,group,"Africa/Lagos");}
    TripEntity trip(int offset){var trip=new TripEntity();trip.setId(UUID.randomUUID());trip.setDriver(user);trip.setDevice(device);trip.setStartedAt(from.plusSeconds(offset));trip.setEndedAt(from.plusSeconds(offset+3600));trip.setStatus("COMPLETED");return trip;}
    @Test void foreignTenantAndVehicleCannotExpandAccess(){assertTrue(service.rows(filter("trips",0,List.of(UUID.randomUUID()),null)).isEmpty());assertThrows(NotFoundException.class,()->service.rows(filter("trips",0,null,UUID.randomUUID())));verifyNoInteractions(trips,telemetry);}
    @Test void missingMileageStaysUnavailableAndDistanceFilterExcludesIt(){var trip=trip(0);when(trips.findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(anyList(),eq(from),eq(to),any())).thenReturn(List.of(trip));when(telemetry.aggregateTripMileage(anyList(),eq(to))).thenReturn(List.of());var row=service.rows(filter("trips",0,null,null)).get(0);assertNull(row.distanceKm());assertEquals(3600,row.durationSeconds());assertTrue(service.rows(filter("trips",0.1,null,null)).isEmpty());}
    @Test void groupedTotalsDoNotPresentPartialMileageAsComplete(){var first=trip(0);var second=trip(7200);when(trips.findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(anyList(),eq(from),eq(to),any())).thenReturn(List.of(first,second));var mileage=mock(TelemetryEventRepository.TripMileage.class);when(mileage.getTripId()).thenReturn(first.getId());when(mileage.getSamples()).thenReturn(3L);when(mileage.getDistanceM()).thenReturn(12000d);when(telemetry.aggregateTripMileage(anyList(),eq(to))).thenReturn(List.of(mileage));var rows=service.rows(filter("vehicle",0,null,null));assertEquals(1,rows.size());assertEquals(2,rows.get(0).tripCount());assertNull(rows.get(0).distanceKm());var filtered=service.rows(filter("trips",10,null,null));assertEquals(1,filtered.size());assertEquals(12d,filtered.get(0).distanceKm());assertEquals(1,service.page(filtered,0,25,"startedAt,desc").totalElements());}
    @Test void periodAndGroupingValidationHappensBeforeQueries(){assertThrows(BadRequestException.class,()->service.rows(new FleetTripService.Filter(from,from.plusSeconds(32L*86400),null,null,"","",0,0,"trips","Africa/Lagos")));assertThrows(BadRequestException.class,()->service.rows(filter("invalid",0,null,null)));verifyNoInteractions(users,devices,trips,telemetry);}
}
