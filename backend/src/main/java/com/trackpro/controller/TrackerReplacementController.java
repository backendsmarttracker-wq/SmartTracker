package com.trackpro.controller;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.service.TrackerReplacementService;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/devices")
public class TrackerReplacementController {
    private final TrackerReplacementService replacement;

    public TrackerReplacementController(TrackerReplacementService replacement) { this.replacement = replacement; }

    /** Fit a different tracker to the same vehicle, keeping its history, licence and settings. */
    @PostMapping("/{id}/replace-tracker")
    public DeviceDto replace(@PathVariable UUID id, @RequestBody TrackerReplacementService.Request request) {
        return replacement.replace(id, request);
    }
}
