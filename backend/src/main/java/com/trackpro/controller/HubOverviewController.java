package com.trackpro.controller;
import com.trackpro.service.HubOverviewService;
import java.util.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/workspaces/{module}/overview")
public class HubOverviewController {
    private final HubOverviewService service;
    public HubOverviewController(HubOverviewService service){this.service=service;}
    @GetMapping public HubOverviewService.Overview get(@PathVariable String module,@RequestParam(required=false)List<UUID> organisationId){return service.get(module,organisationId);}
}
