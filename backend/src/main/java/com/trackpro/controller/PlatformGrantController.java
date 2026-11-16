package com.trackpro.controller;

import com.trackpro.service.PlatformGrantService;
import com.trackpro.service.PlatformGrantService.Grant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/platform-administrators/{id}/grants")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformGrantController {
    private final PlatformGrantService service;
    public PlatformGrantController(PlatformGrantService service){this.service=service;}
    @GetMapping public List<PlatformGrantService.Grant> list(@PathVariable UUID id){return service.list(id);}
    @PutMapping public List<PlatformGrantService.Grant> replace(@PathVariable UUID id,@Valid @RequestBody Request request){return service.replace(id,request.grants());}
    public record Request(@NotNull @Size(max=100)List<@NotNull @Valid Grant> grants){}
}
