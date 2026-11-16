package com.trackpro.controller;

import com.trackpro.security.DeviceQuarantine;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/device-quarantine")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('SUPER_ADMIN')")
public class AdminQuarantineController {
    private final DeviceQuarantine quarantine;
    public AdminQuarantineController(DeviceQuarantine quarantine){this.quarantine=quarantine;}
    @GetMapping public List<DeviceQuarantine.Pending> list(@RequestParam(defaultValue="50")int limit){return quarantine.pending(limit);}
    @PostMapping("/{id}/approve") public Map<String,UUID> approve(@PathVariable UUID id,@Valid @RequestBody Approval request){return Map.of("deviceId",quarantine.approve(id,request.confirmedImei(),request.organisationId(),request.ownerId(),request.name(),request.verificationNote()));}
    @PostMapping("/{id}/reject") public void reject(@PathVariable UUID id,@Valid @RequestBody Rejection request){quarantine.reject(id,request.note());}
    public record Approval(@NotBlank @Size(max=32)String confirmedImei,@NotNull UUID organisationId,UUID ownerId,@NotBlank @Size(max=120)String name,@NotBlank @Size(min=10,max=1000)String verificationNote){}
    public record Rejection(@NotBlank @Size(min=10,max=1000)String note){}
}
