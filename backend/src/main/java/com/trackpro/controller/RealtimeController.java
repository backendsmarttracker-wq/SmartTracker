package com.trackpro.controller;

import com.trackpro.security.*;
import com.trackpro.service.WorkspaceAccessService;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/realtime")
public class RealtimeController {
    private final JwtService jwt;private final WorkspaceAccessService access;private final RealtimeFleetAccess fleet;
    public RealtimeController(JwtService jwt,WorkspaceAccessService access,RealtimeFleetAccess fleet){this.jwt=jwt;this.access=access;this.fleet=fleet;}
    @PostMapping("/ticket") public ResponseEntity<Map<String,Object>> ticket(){
        var snapshot=access.snapshot(CurrentUser.userId()).orElseThrow(()->new AccessDeniedException("Account is not active"));
        if(!snapshot.permits("/api/v1/live-tracking/objects","GET"))throw new AccessDeniedException("Live tracking is not enabled");
        return ResponseEntity.ok().header("cache-control","private, no-store").body(Map.of("ticket",jwt.createSocketTicket(snapshot.userId(),snapshot.tokenVersion(),Instant.now()),"expiresIn",60,
                // Destinations this viewer may subscribe to; fleet-wide topics are offered to root only.
                "topics",fleet.topics(snapshot.userId())));
    }
}
