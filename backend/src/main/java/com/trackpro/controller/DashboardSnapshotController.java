package com.trackpro.controller;

import com.trackpro.service.DashboardSnapshotService;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardSnapshotController {
    private final DashboardSnapshotService dashboard;
    public DashboardSnapshotController(DashboardSnapshotService dashboard){this.dashboard=dashboard;}
    @GetMapping("/snapshot")
    public DashboardSnapshotService.Snapshot snapshot(@RequestParam(required=false) List<UUID> organisationId){return dashboard.snapshot(organisationId);}
}
