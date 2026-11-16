package com.trackpro.controller;
import com.trackpro.service.FuelSensorWorkspaceService;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/fuel/sensors")
public class FuelSensorWorkspaceController {
    private final FuelSensorWorkspaceService service;
    public FuelSensorWorkspaceController(FuelSensorWorkspaceService service){this.service=service;}
    @GetMapping public Page<FuelSensorWorkspaceService.Sensor> page(@PageableDefault(size=25)Pageable page,@RequestParam(defaultValue="")String search,@RequestParam(required=false)List<UUID> organisationId){return service.page(page,search,organisationId);}
}
