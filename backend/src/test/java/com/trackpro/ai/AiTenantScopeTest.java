package com.trackpro.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AiTenantScopeTest {
    final DeviceRepository devices=mock(DeviceRepository.class);final UserRepository users=mock(UserRepository.class);final DeviceAlertRepository alerts=mock(DeviceAlertRepository.class);final MaintenanceRepository maintenance=mock(MaintenanceRepository.class);
    final com.trackpro.service.FleetReadScope readScope=mock(com.trackpro.service.FleetReadScope.class);
    final com.trackpro.service.MaintenanceWorkspaceService workOrders=mock(com.trackpro.service.MaintenanceWorkspaceService.class);
    final FleetToolRegistry tools=new FleetToolRegistry(devices,mock(TelemetryEventRepository.class),alerts,mock(TripRepository.class),mock(FuelReadingRepository.class),maintenance,users,new ObjectMapper(),mock(FleetAiCapabilityCatalog.class),readScope,workOrders);
    final UUID userId=UUID.randomUUID(),a=UUID.randomUUID(),b=UUID.randomUUID();
    @BeforeEach void prepare(){var user=new UserEntity();user.setId(userId);user.setDisplayName("Scope QA");var org=new OrganisationEntity();org.setId(a);user.setOrganisation(org);when(users.findById(userId)).thenReturn(Optional.of(user));login("SUPER_ADMIN");when(readScope.devices(null,"ai","vehicles")).thenReturn(List.of(device(a),device(b)));when(readScope.devices(List.of(a),"ai","vehicles")).thenReturn(List.of(device(a)));}
    void login(String role){var principal=new TrackProUserPrincipal(userId,"scope@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    DeviceEntity device(UUID tenant){var device=new DeviceEntity();device.setId(UUID.randomUUID());var org=new OrganisationEntity();org.setId(tenant);device.setOrganisation(org);device.setName(tenant.equals(a)?"Tenant A vehicle":"Tenant B vehicle");return device;}
    @AfterEach void clear(){SecurityContextHolder.clearContext();assertNull(AiTenantScope.current());}
    @Test void allSelectedAndEmptyScopesAreDistinct(){assertEquals(2,tools.currentScope().fleet().size());String all=tools.currentScope().identity();try(var selected=AiTenantScope.select(List.of(a))){var scope=tools.currentScope();assertEquals(1,scope.fleet().size());assertEquals(a,scope.fleet().get(0).getOrganisation().getId());assertNotEquals(all,scope.identity());}try(var selected=AiTenantScope.select(List.of())){assertTrue(tools.currentScope().fleet().isEmpty());assertNotEquals(all,tools.currentScope().identity());}assertEquals(2,tools.currentScope().fleet().size());}
    @Test void requestedTenantCannotExpandOrdinaryUsersAccess(){login("ADMIN");when(readScope.devices(List.of(b),"ai","vehicles")).thenThrow(new org.springframework.security.access.AccessDeniedException("Outside scope"));try(var selected=AiTenantScope.select(List.of(b))){assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tools.currentScope());}verify(devices,never()).findAll(any(Pageable.class));}
    @Test void scopedAlertsUseOnlySelectedDeviceIds(){try(var selected=AiTenantScope.select(List.of(a))){var scope=tools.currentScope();tools.execute("active_alerts",Map.of(),scope);verify(alerts).findByDeviceIdInAndAcknowledgedFalseOrderByAlertTimeDesc(eq(scope.fleet().stream().map(DeviceEntity::getId).toList()),any());verify(alerts,never()).findByDeviceOwnerOrOrgOrderByAlertTimeDesc(any(),any(),any());}}
    @Test void nestedScopeAlwaysRestoresPreviousSelection(){try(var outer=AiTenantScope.select(List.of(a))){assertEquals(List.of(a),AiTenantScope.current());try(var inner=AiTenantScope.select(List.of(b))){assertEquals(List.of(b),AiTenantScope.current());}assertEquals(List.of(a),AiTenantScope.current());}assertNull(AiTenantScope.current());}
}
