package com.trackpro.controller;

import com.trackpro.dto.device.DeviceCreateRequest;
import com.trackpro.dto.device.DeviceDto;
import com.trackpro.dto.device.DeviceUpdateRequest;
import com.trackpro.service.DeviceService;
import com.trackpro.service.DeviceControlService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices")
public class DeviceController {
    private final DeviceService deviceService;
    private final DeviceControlService deviceControlService;
    private final com.trackpro.service.DeviceDirectoryService directory;

    public DeviceController(DeviceService deviceService, DeviceControlService deviceControlService,com.trackpro.service.DeviceDirectoryService directory) {
        this.deviceService = deviceService;
        this.deviceControlService = deviceControlService;
        this.directory=directory;
    }

    @GetMapping
    public Page<DeviceDto> list(@PageableDefault(size = 20) Pageable pageable,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "") String search,
            @org.springframework.web.bind.annotation.RequestParam(required = false) java.util.List<UUID> organisationId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="all")String kind) {
        return directory.page(pageable, search, organisationId,kind);
    }
    @GetMapping("/cursor")
    public com.trackpro.service.DeviceDirectoryService.CursorPage cursor(
            @org.springframework.web.bind.annotation.RequestParam(required=false)String after,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="200")int limit,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="")String search,
            @org.springframework.web.bind.annotation.RequestParam(required=false)java.util.List<UUID> organisationId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue="all")String kind){return directory.cursor(after,limit,search,organisationId,kind);}

    @PostMapping
    public DeviceDto create(@Valid @RequestBody DeviceCreateRequest req) {
        return deviceService.createMine(req);
    }

    @GetMapping("/{id}")
    public DeviceDto get(@PathVariable UUID id) {
        return deviceService.getMine(id);
    }

    @org.springframework.beans.factory.annotation.Autowired private com.trackpro.service.DeviceImportService importer;

    public record ImportRequest(@jakarta.validation.constraints.NotNull java.util.List<com.trackpro.service.DeviceImportService.Row> rows) {}

    /** CSV import into the caller's account; each row is validated like a single add and reported if rejected. */
    @PostMapping("/import")
    public com.trackpro.service.DeviceImportService.Result importDevices(@Valid @RequestBody ImportRequest request) {
        return importer.importRows(request.rows());
    }

    @PutMapping("/{id}")
    public DeviceDto update(@PathVariable UUID id, @Valid @RequestBody DeviceUpdateRequest req) {
        return deviceService.updateMine(id, req);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id) {
        deviceService.deleteMine(id);
    }

    @PostMapping("/{id}/immobilise")
    public java.util.Map<String, Object> immobilise(@PathVariable UUID id,@org.springframework.web.bind.annotation.RequestHeader(value="Idempotency-Key",required=false) String key) {
        return deviceControlService.immobilise(id,com.trackpro.service.IdempotencyKeys.require(key));
    }

    @PostMapping("/{id}/mobilise")
    public java.util.Map<String, Object> mobilise(@PathVariable UUID id,@org.springframework.web.bind.annotation.RequestHeader(value="Idempotency-Key",required=false) String key) {
        return deviceControlService.mobilise(id,com.trackpro.service.IdempotencyKeys.require(key));
    }
}
