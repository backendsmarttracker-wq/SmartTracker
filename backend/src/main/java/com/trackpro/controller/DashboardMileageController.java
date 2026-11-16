package com.trackpro.controller;

import com.trackpro.service.DashboardMileageService;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

@RestController
public class DashboardMileageController {
    private final DashboardMileageService mileage;
    public DashboardMileageController(DashboardMileageService mileage){this.mileage=mileage;}
    public record MileageRow(UUID deviceId,String vehiclePlate,String name,UUID organisationId,Double distanceKm,long tripCount,long samples){}
    @GetMapping("/api/v1/dashboard/mileage")
    public Page<MileageRow> mileage(@RequestParam Instant from,@RequestParam Instant to,
            @RequestParam(required=false)List<UUID> organisationId,@RequestParam(defaultValue="0")int page,
            @RequestParam(defaultValue="50")int size,@RequestParam(defaultValue="")String search){
        return mileage.list(from,to,organisationId,page,size,search);
    }
}
