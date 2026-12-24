package com.trackpro.controller;

import com.trackpro.service.FleetTrendsService;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class FleetTrendsController {
    private final FleetTrendsService trends;
    public FleetTrendsController(FleetTrendsService trends){this.trends=trends;}
    @GetMapping("/api/v1/dashboard/trends")
    public FleetTrendsService.Trends trends(@RequestParam(defaultValue="7")int days,@RequestParam(defaultValue="UTC")String timeZone,@RequestParam(required=false)List<UUID> organisationId){
        return trends.trends(days,timeZone,organisationId);
    }
}
