package com.trackpro.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.security.CurrentUser;
import com.trackpro.service.FleetService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FleetAiActionService {
    private static final Set<String> RESTRICTED = Set.of("remote_immobilization", "configure_device", "delete_user",
            "change_billing", "delete_vehicle", "delete_device");
    private final FleetAiActionAuditRepository audits;
    private final FleetToolRegistry tools;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.service.WorkspaceAccessService access;
    private final com.trackpro.service.MaintenanceWorkspaceService maintenance;
    private final ObjectMapper mapper;

    public FleetAiActionService(FleetAiActionAuditRepository audits, FleetToolRegistry tools,
            com.trackpro.service.MaintenanceWorkspaceService maintenance, ObjectMapper mapper) {
        this.audits = audits;
        this.tools = tools;
        this.maintenance = maintenance;
        this.mapper = mapper;
    }

    @Transactional
    public ActionResponse propose(String action, Map<String, String> parameters, String recommendation) {
        requireManager();
        if (RESTRICTED.contains(action)) throw new BadRequestException("This action is restricted and cannot be executed by Fleet AI");
        if (!"create_maintenance_ticket".equals(action)) throw new BadRequestException("Unsupported Fleet AI action");
        FleetToolRegistry.FleetScope scope = tools.currentScope();
        String vehicle = parameters == null ? null : parameters.get("vehicle");
        if (vehicle == null || scope.fleet().stream().noneMatch(item -> item.getName().equalsIgnoreCase(vehicle)
                || item.getVehiclePlate() != null && item.getVehiclePlate().equalsIgnoreCase(vehicle))) {
            throw new NotFoundException("Vehicle not found in your fleet");
        }
        var target=scope.fleet().stream().filter(item->item.getName().equalsIgnoreCase(vehicle)||item.getVehiclePlate()!=null&&item.getVehiclePlate().equalsIgnoreCase(vehicle)).findFirst().orElseThrow();
        var boundParameters=new java.util.LinkedHashMap<>(parameters);boundParameters.put("deviceId",target.getId().toString());
        FleetAiActionAudit audit = new FleetAiActionAudit();
        audit.setRequestId(UUID.randomUUID());
        audit.setUserId(scope.userId());
        audit.setOrganisationId(scope.orgId());
        audit.setAction(action);
        audit.setSafetyLevel(SafetyLevel.LEVEL_3_CONFIRMATION_REQUIRED.name());
        try { audit.setParametersJson(mapper.writeValueAsString(boundParameters)); }
        catch (Exception error) { throw new BadRequestException("Invalid action parameters"); }
        audit.setRecommendation(recommendation);
        audit.setStatus("PENDING");
        audits.save(audit);
        return response(audit, "Create a maintenance ticket for " + vehicle + ".");
    }

    @Transactional
    public ActionResponse confirm(UUID id) {
        requireManager();
        FleetAiActionAudit audit = audits.findByIdAndUserId(id, CurrentUser.userId())
                .orElseThrow(() -> new NotFoundException("Action proposal not found"));
        if (!"PENDING".equals(audit.getStatus())) throw new BadRequestException("Action is no longer awaiting confirmation");
        if (audit.getCreatedAt().plusSeconds(900).isBefore(Instant.now())) {
            audit.setStatus("EXPIRED");
            return response(audit,"Action confirmation has expired. Create a new proposal.");
        }
        try {
            Map<String, String> params = mapper.readValue(audit.getParametersJson(), new TypeReference<>() {});
            FleetToolRegistry.FleetScope scope = tools.currentScope();
            var device = scope.fleet().stream().filter(item -> params.containsKey("deviceId") ? item.getId().toString().equals(params.get("deviceId")) : item.getName().equalsIgnoreCase(params.get("vehicle"))
                    || item.getVehiclePlate() != null && item.getVehiclePlate().equalsIgnoreCase(params.get("vehicle")))
                    .findFirst().orElseThrow(() -> new NotFoundException("Vehicle not found in your fleet"));
            String task = params.getOrDefault("task", "Fleet AI inspection request");
            maintenance.create(new FleetService.MaintenanceRequest(device.getId(), device.getVehiclePlate(),
                    task, "PENDING", LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1), null, "Created after explicit Fleet AI confirmation"));
            audit.setConfirmedAt(Instant.now());
            audit.setExecutedAt(Instant.now());
            audit.setStatus("COMPLETED");
            audit.setExecutionResult("Maintenance ticket created");
            return response(audit, "Maintenance ticket created for " + device.getName() + ".");
        } catch (BadRequestException | NotFoundException | org.springframework.security.access.AccessDeniedException error) { throw error; }
        catch (Exception error) { throw new IllegalStateException("Unable to execute Fleet AI action", error); }
    }

    @Transactional
    public ActionResponse cancel(UUID id) {
        FleetAiActionAudit audit = audits.findByIdAndUserId(id, CurrentUser.userId())
                .orElseThrow(() -> new NotFoundException("Action proposal not found"));
        if ("PENDING".equals(audit.getStatus())) audit.setStatus("CANCELLED");
        return response(audit,"CANCELLED".equals(audit.getStatus())?"Action cancelled.":"COMPLETED".equals(audit.getStatus())?"This action has already been completed.":"This action is no longer awaiting confirmation.");
    }

    private void requireManager() {
        if(access!=null&&!access.snapshot(CurrentUser.userId()).map(snapshot->"WRITE".equals(snapshot.moduleAccess().get("maintenance"))).orElse(false))throw new org.springframework.security.access.AccessDeniedException("Maintenance write access is required for this action");
        if (CurrentUser.principal().roles().stream().noneMatch(Set.of("SUPER_ADMIN", "ADMIN", "TENANT_ADMIN", "FLEET_MANAGER")::contains))
            throw new com.trackpro.exception.UnauthorizedException("Fleet manager permission is required for this action");
    }

    private ActionResponse response(FleetAiActionAudit value, String summary) {
        return new ActionResponse(value.getId(), value.getAction(), value.getSafetyLevel(), value.getStatus(), summary,
                "PENDING".equals(value.getStatus()));
    }

    public enum SafetyLevel { LEVEL_1_READ_ONLY, LEVEL_2_LOW_RISK_ACTION, LEVEL_3_CONFIRMATION_REQUIRED, LEVEL_4_RESTRICTED }
    public record ActionResponse(UUID actionId, String action, String safetyLevel, String status, String summary,
                                 boolean requiresConfirmation) {}
}
