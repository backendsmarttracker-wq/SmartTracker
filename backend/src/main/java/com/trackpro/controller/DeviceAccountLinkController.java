package com.trackpro.controller;

import com.trackpro.service.DeviceAccountLinkService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Primary (ownership move with a destination seat) and secondary (visibility only) account links for a vehicle. */
@RestController
@RequestMapping("/api/v1/devices/{id}/account-links")
public class DeviceAccountLinkController {
    public record LinkRequest(@NotNull UUID organisationId, @NotNull DeviceAccountLinkService.Mode mode) {}
    private final DeviceAccountLinkService links;
    public DeviceAccountLinkController(DeviceAccountLinkService links) { this.links = links; }

    @GetMapping
    public DeviceAccountLinkService.Overview overview(@PathVariable UUID id) { return links.overview(id); }

    @PostMapping
    public DeviceAccountLinkService.Overview link(@PathVariable UUID id, @Valid @RequestBody LinkRequest request) {
        return links.link(id, request.organisationId(), request.mode());
    }

    @DeleteMapping("/{organisationId}")
    public DeviceAccountLinkService.Overview unlink(@PathVariable UUID id, @PathVariable UUID organisationId) {
        return links.unlink(id, organisationId);
    }
}
