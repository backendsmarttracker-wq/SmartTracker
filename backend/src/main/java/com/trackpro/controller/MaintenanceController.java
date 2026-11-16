package com.trackpro.controller;

import com.trackpro.model.MaintenanceRecord;
import com.trackpro.service.FleetService;
import com.trackpro.service.FleetService.MaintenanceRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/maintenance")
public class MaintenanceController {
    public record MaintenanceDto(UUID id,UUID deviceId,UUID organisationId,String vehiclePlate,String task,String status,java.time.LocalDate dueDate,java.time.Instant completedAt,java.math.BigDecimal cost,String notes,java.time.Instant createdAt) {}
    private MaintenanceDto dto(MaintenanceRecord record){return new MaintenanceDto(record.getId(),record.getDevice()==null?null:record.getDevice().getId(),record.getOrganisation()==null?null:record.getOrganisation().getId(),record.getVehiclePlate(),record.getTask(),record.getStatus(),record.getDueDate(),record.getCompletedAt(),record.getCost(),record.getNotes(),record.getCreatedAt());}

    private final com.trackpro.service.MaintenanceWorkspaceService workspace;

    public MaintenanceController(com.trackpro.service.MaintenanceWorkspaceService workspace) {
        this.workspace = workspace;
    }

    @GetMapping
    public Page<MaintenanceDto> list(@PageableDefault(size = 50) Pageable pageable,@RequestParam(defaultValue="") String search,@RequestParam(required=false) java.util.List<UUID> organisationId,@RequestParam(required=false) String status) {
        return workspace.list(pageable,search,organisationId,status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MaintenanceDto create(@Valid @RequestBody MaintenanceRequest req) {
        return dto(workspace.create(req));
    }

    @PutMapping("/{id}")
    public MaintenanceDto update(@PathVariable UUID id, @Valid @RequestBody MaintenanceRequest req) {
        return dto(workspace.update(id, req));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        workspace.delete(id);
    }
}
