package com.trackpro.controller;

import com.trackpro.service.DeviceCommandService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Device commands over GPRS: presets, connection state and history (GET); send a preset or custom text (POST). */
@RestController
@RequestMapping("/api/v1/devices/{id}/commands")
public class DeviceCommandController {
    private final DeviceCommandService commands;

    public DeviceCommandController(DeviceCommandService commands) { this.commands = commands; }

    public record SendRequest(@Size(max = 40) String preset, @Size(max = 160) String text,
                              @Min(10) @Max(3600) Integer intervalSeconds) {}

    @GetMapping
    public DeviceCommandService.Overview overview(@PathVariable UUID id) { return commands.overview(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DeviceCommandService.CommandView send(@PathVariable UUID id, @jakarta.validation.Valid @RequestBody SendRequest request) {
        return commands.send(id, request.preset(), request.text(), request.intervalSeconds());
    }
}
