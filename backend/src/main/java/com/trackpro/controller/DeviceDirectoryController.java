package com.trackpro.controller;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.security.PlatformCapability;
import com.trackpro.service.*;
import java.time.Instant;
import java.util.*;
import org.springframework.web.bind.annotation.*;

/** Minimal device identities for forms; functional module permission and object scope both apply. */
@RestController @RequestMapping("/api/v1/directory/{module}/devices")
public class DeviceDirectoryController {
    private final DeviceDirectoryService directory;
    public DeviceDirectoryController(DeviceDirectoryService directory){this.directory=directory;}
    public record Choice(UUID id,String name,String vehiclePlate,String imei,UUID organisationId){}
    public record Choices(List<Choice> content,String nextCursor,boolean hasMore,Instant asOf){}
    private static void module(String value){if(!WorkspaceAccessService.MODULES.contains(value))throw new com.trackpro.exception.BadRequestException("Unknown directory module");}
    @GetMapping public Choices choices(@PathVariable String module,@RequestParam(required=false)String after,@RequestParam(defaultValue="20")int limit,@RequestParam(defaultValue="")String search,@RequestParam(defaultValue="all")String kind,@RequestParam(required=false)List<UUID> organisationId){
        module(module);var page=directory.cursor(after,limit,search,organisationId,kind);
        return new Choices(page.content().stream().map(DeviceDirectoryController::choice).toList(),page.nextCursor(),page.hasMore(),page.asOf());
    }
    @GetMapping("/{id}") public Choice choice(@PathVariable String module,@PathVariable UUID id){module(module);var device=directory.require(id,PlatformCapability.DEVICE_READ);return new Choice(device.getId(),device.getName(),device.getVehiclePlate(),device.getImei(),device.getOrganisation()==null?null:device.getOrganisation().getId());}
    private static Choice choice(DeviceDto row){return new Choice(row.id(),row.name(),row.vehiclePlate(),row.imei(),row.organisationId());}
}
