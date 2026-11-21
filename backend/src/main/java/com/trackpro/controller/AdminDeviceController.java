package com.trackpro.controller;

import com.trackpro.dto.admin.AdminBulkDeviceRequest;
import com.trackpro.dto.admin.AdminDeviceDto;
import com.trackpro.dto.admin.AdminDeviceUpdateRequest;
import com.trackpro.dto.admin.AdminMapObjectDto;
import com.trackpro.service.AdminMapService;
import com.trackpro.service.AdminDeviceService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/devices")
public class AdminDeviceController {

    private final AdminDeviceService service;
    private final AdminMapService mapService;

    public AdminDeviceController(AdminDeviceService service, AdminMapService mapService) {
        this.service = service;
        this.mapService = mapService;
    }

    @GetMapping
    public Page<AdminDeviceDto> list(@PageableDefault(size = 50) Pageable pageable,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "") String search,
            @org.springframework.web.bind.annotation.RequestParam(required = false) List<String> status,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean plated,
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID organisationId) {
        Pageable bounded = org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), Math.min(200, Math.max(1, pageable.getPageSize())), pageable.getSort());
        return service.search(search, status, plated, organisationId, bounded);
    }

    @GetMapping("/map")
    public List<AdminMapObjectDto> map() {
        return mapService.snapshot();
    }

    @GetMapping("/{id}")
    public AdminDeviceDto get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/bulk")
    @ResponseStatus(HttpStatus.CREATED)
    public List<AdminDeviceDto> bulkAdd(@Valid @RequestBody AdminBulkDeviceRequest req) {
        return service.bulkAdd(req);
    }

    @PutMapping("/{id}")
    public AdminDeviceDto update(@PathVariable UUID id, @RequestBody AdminDeviceUpdateRequest req) {
        return service.update(id, req);
    }

    @PatchMapping("/{id}/assign")
    public AdminDeviceDto assign(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        String orgIdStr = body.get("organisationId");
        if (orgIdStr == null || orgIdStr.isBlank()) {
            throw new com.trackpro.exception.BadRequestException("organisationId is required");
        }
        return service.assignOrganisation(id, UUID.fromString(orgIdStr));
    }

    @PatchMapping("/{id}/assign-user")
    public AdminDeviceDto assignUser(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        String userIdStr = body.get("userId");
        if (userIdStr == null || userIdStr.isBlank()) {
            throw new com.trackpro.exception.BadRequestException("userId is required");
        }
        return service.assignUser(id, UUID.fromString(userIdStr));
    }

    @PatchMapping("/{id}/assign-users")
    public AdminDeviceDto assignUsers(@PathVariable UUID id, @RequestBody Map<String, List<String>> body) {
        List<UUID> userIds = body.getOrDefault("userIds", List.of()).stream()
                .map(UUID::fromString)
                .toList();
        return service.assignUsers(id, userIds);
    }

    @PatchMapping("/{id}/unassign")
    public AdminDeviceDto unassign(@PathVariable UUID id) {
        return service.unassign(id);
    }

    @PostMapping("/{imei}/check")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void checkActivation(@PathVariable String imei) {
        service.checkActivation(imei);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        service.delete(id);
    }
}
