package com.trackpro.controller;

import com.trackpro.service.FuelEventReviewService;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/fuel/events")
public class FuelEventReviewController {
    private final FuelEventReviewService service;
    public FuelEventReviewController(FuelEventReviewService service){this.service=service;}
    @GetMapping public List<FuelEventReviewService.Row> list(@RequestParam Instant from,@RequestParam Instant to,@RequestParam(required=false) List<UUID> organisationId,@RequestParam(required=false) UUID deviceId){return service.list(from,to,organisationId,deviceId);}
    @PutMapping("/{id}/review") public FuelEventReviewService.Row review(@PathVariable UUID id,@RequestBody FuelEventReviewService.Review request){return service.review(id,request);}
}
