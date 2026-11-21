package com.trackpro.controller;

import com.trackpro.service.FuelOverviewService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Fuel Hub overview figures for the caller's scope (optionally narrowed to selected accounts) and period. */
@RestController
@RequestMapping("/api/v1/fuel/overview")
public class FuelOverviewController {
    private final FuelOverviewService overview;

    public FuelOverviewController(FuelOverviewService overview) { this.overview = overview; }

    @GetMapping
    public FuelOverviewService.Overview get(@RequestParam(required = false) Instant from,
                                            @RequestParam(required = false) Instant to,
                                            @RequestParam(required = false) List<UUID> organisationId) {
        return overview.overview(from, to, organisationId);
    }
}
