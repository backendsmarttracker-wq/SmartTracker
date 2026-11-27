package com.trackpro.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.service.DeviceModelCatalogue;
import org.springframework.web.bind.annotation.*;
@RestController
public class DeviceModelCatalogueController {
    private final DeviceModelCatalogue catalogue;
    public DeviceModelCatalogueController(DeviceModelCatalogue catalogue){this.catalogue=catalogue;}
    @GetMapping("/api/v1/devices/models") public JsonNode models(){return catalogue.models();}
}
