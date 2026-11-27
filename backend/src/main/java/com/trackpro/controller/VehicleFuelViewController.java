package com.trackpro.controller;
import com.trackpro.service.VehicleFuelViewService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/fuel/vehicles")
public class VehicleFuelViewController {
    private final VehicleFuelViewService service;
    public VehicleFuelViewController(VehicleFuelViewService service){this.service=service;}
    @GetMapping("/{id}") public VehicleFuelViewService.View view(@PathVariable UUID id,@RequestParam Instant from,@RequestParam Instant to){return service.view(id,from,to);}
}
