package com.trackpro.controller;

import com.trackpro.dto.alert.AlertNotificationSettingDto;
import com.trackpro.dto.alert.AlertNotificationSettingRequest;
import com.trackpro.service.AlertNotificationSettingService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/telemetry/alert-settings")
public class AlertNotificationSettingController {
    private final AlertNotificationSettingService service;

    public AlertNotificationSettingController(AlertNotificationSettingService service) {
        this.service = service;
    }

    @GetMapping
    public List<AlertNotificationSettingDto> list() {
        return service.listMine();
    }

    @GetMapping("/{alertKey}")
    public AlertNotificationSettingDto get(@PathVariable String alertKey) {
        return service.getMine(alertKey);
    }

    @PutMapping("/{alertKey}")
    public AlertNotificationSettingDto save(
            @PathVariable String alertKey,
            @Valid @RequestBody AlertNotificationSettingRequest req
    ) {
        return service.saveMine(alertKey, req);
    }
}
