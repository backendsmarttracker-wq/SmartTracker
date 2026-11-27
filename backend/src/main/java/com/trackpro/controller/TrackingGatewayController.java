package com.trackpro.controller;

import com.trackpro.gateway.TrackingGatewayService;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
public class TrackingGatewayController {
    private final TrackingGatewayService service;
    public TrackingGatewayController(TrackingGatewayService service){this.service=service;}
    @GetMapping("/api/v1/devices/gateway-protocols") public Map<String,Object> protocols(){return service.catalogue();}
    @GetMapping("/api/v1/devices/{id}/gateway") public Map<String,Object> status(@PathVariable UUID id){return service.status(id);}
    @PutMapping("/api/v1/devices/{id}/gateway") public Map<String,Object> connect(@PathVariable UUID id,@RequestBody TrackingGatewayService.Connection request){return service.connect(id,request);}
    @GetMapping("/api/v1/fuel/setup/{id}") public Map<String,Object> setup(@PathVariable UUID id){return service.fuelSetup(id);}
    @PutMapping("/api/v1/fuel/setup/{id}") public Map<String,Object> source(@PathVariable UUID id,@RequestBody TrackingGatewayService.Source request){return service.saveSource(id,request);}
}
