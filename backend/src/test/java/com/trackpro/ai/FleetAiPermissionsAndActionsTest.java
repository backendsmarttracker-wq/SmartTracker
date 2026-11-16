package com.trackpro.ai;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.UnauthorizedException;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.service.MaintenanceWorkspaceService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class FleetAiPermissionsAndActionsTest {
    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    @Test
    void viewerCannotUseManagerOnlyDriverIntelligence() {
        authenticate("VIEWER");
        FleetAiCapabilityCatalog catalog = new FleetAiCapabilityCatalog();
        assertThatThrownBy(() -> catalog.requireAccess("get_driver_risk_summary"))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void restrictedActionsAreRejectedEvenForManagers() {
        authenticate("FLEET_MANAGER");
        FleetAiActionService service = new FleetAiActionService(mock(FleetAiActionAuditRepository.class),
                mock(FleetToolRegistry.class), mock(MaintenanceWorkspaceService.class), new ObjectMapper());
        assertThatThrownBy(() -> service.propose("remote_immobilization", Map.of(), "Stop vehicle"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("restricted");
    }
    @Test void disabledFuelModuleCannotBeReadThroughAi(){
        authenticate("ADMIN");var access=mock(com.trackpro.service.WorkspaceAccessService.class);var principal=com.trackpro.security.CurrentUser.principal();org.mockito.Mockito.when(access.snapshot(principal.userId())).thenReturn(java.util.Optional.of(new com.trackpro.service.WorkspaceAccessService.Snapshot(principal.userId(),principal.email(),principal.roles(),0,Map.of("control","READ","fuel","NONE"))));var catalog=new FleetAiCapabilityCatalog();org.springframework.test.util.ReflectionTestUtils.setField(catalog,"access",access);assertThatThrownBy(()->catalog.requireAccess("get_fuel_level")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);org.junit.jupiter.api.Assertions.assertDoesNotThrow(()->catalog.requireAccess("get_vehicle_status"));
    }
    @Test void managerNeedsMaintenanceWriteAccessForAiActions(){
        authenticate("ADMIN");var access=mock(com.trackpro.service.WorkspaceAccessService.class);var principal=com.trackpro.security.CurrentUser.principal();org.mockito.Mockito.when(access.snapshot(principal.userId())).thenReturn(java.util.Optional.of(new com.trackpro.service.WorkspaceAccessService.Snapshot(principal.userId(),principal.email(),principal.roles(),0,Map.of("maintenance","READ"))));var service=new FleetAiActionService(mock(FleetAiActionAuditRepository.class),mock(FleetToolRegistry.class),mock(MaintenanceWorkspaceService.class),new ObjectMapper());org.springframework.test.util.ReflectionTestUtils.setField(service,"access",access);assertThatThrownBy(()->service.propose("create_maintenance_ticket",Map.of("vehicle","Test"),"Inspection")).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void expiredConfirmationReturnsExpiredWithoutCreatingWork(){
        authenticate("TENANT_ADMIN");var repository=mock(FleetAiActionAuditRepository.class);var maintenance=mock(MaintenanceWorkspaceService.class);var tools=mock(FleetToolRegistry.class);var id=UUID.randomUUID();var audit=new FleetAiActionAudit();audit.setStatus("PENDING");
        org.springframework.test.util.ReflectionTestUtils.setField(audit,"createdAt",java.time.Instant.now().minusSeconds(901));
        org.mockito.Mockito.when(repository.findByIdAndUserId(id,com.trackpro.security.CurrentUser.userId())).thenReturn(java.util.Optional.of(audit));
        var result=new FleetAiActionService(repository,tools,maintenance,new ObjectMapper()).confirm(id);
        org.junit.jupiter.api.Assertions.assertEquals("EXPIRED",result.status());org.junit.jupiter.api.Assertions.assertFalse(result.requiresConfirmation());org.mockito.Mockito.verifyNoInteractions(maintenance,tools);
    }
    @Test void confirmationUsesBoundDeviceAndCannotExecuteTwice(){
        authenticate("TENANT_ADMIN");var repository=mock(FleetAiActionAuditRepository.class);var maintenance=mock(MaintenanceWorkspaceService.class);var tools=mock(FleetToolRegistry.class);var id=UUID.randomUUID();var device=new com.trackpro.model.DeviceEntity();device.setId(UUID.randomUUID());device.setName("Renamed vehicle");
        var audit=new FleetAiActionAudit();audit.setStatus("PENDING");audit.setParametersJson("{\"deviceId\":\""+device.getId()+"\",\"vehicle\":\"Previous name\",\"task\":\"Inspection\"}");
        org.mockito.Mockito.when(repository.findByIdAndUserId(id,com.trackpro.security.CurrentUser.userId())).thenReturn(java.util.Optional.of(audit));org.mockito.Mockito.when(tools.currentScope()).thenReturn(new FleetToolRegistry.FleetScope(com.trackpro.security.CurrentUser.userId(),null,"Fixture",List.of(device)));
        var service=new FleetAiActionService(repository,tools,maintenance,new ObjectMapper());org.junit.jupiter.api.Assertions.assertEquals("COMPLETED",service.confirm(id).status());
        assertThatThrownBy(()->service.confirm(id)).isInstanceOf(BadRequestException.class);org.mockito.Mockito.verify(maintenance,org.mockito.Mockito.times(1)).create(org.mockito.ArgumentMatchers.argThat(request->request.deviceId().equals(device.getId())&&request.task().equals("Inspection")));
    }
    @Test void cancellationCannotClaimToUndoCompletedWork(){
        authenticate("TENANT_ADMIN");var repository=mock(FleetAiActionAuditRepository.class);var maintenance=mock(MaintenanceWorkspaceService.class);var id=UUID.randomUUID();var audit=new FleetAiActionAudit();audit.setStatus("COMPLETED");
        org.mockito.Mockito.when(repository.findByIdAndUserId(id,com.trackpro.security.CurrentUser.userId())).thenReturn(java.util.Optional.of(audit));
        var result=new FleetAiActionService(repository,mock(FleetToolRegistry.class),maintenance,new ObjectMapper()).cancel(id);
        org.junit.jupiter.api.Assertions.assertEquals("COMPLETED",result.status());org.junit.jupiter.api.Assertions.assertTrue(result.summary().contains("already been completed"));org.mockito.Mockito.verifyNoInteractions(maintenance);
    }

    private void authenticate(String role) {
        var principal = new TrackProUserPrincipal(UUID.randomUUID(), "user@example.com", "", true, List.of(role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
