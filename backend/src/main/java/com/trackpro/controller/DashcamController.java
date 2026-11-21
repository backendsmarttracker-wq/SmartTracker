package com.trackpro.controller;

import com.trackpro.dto.dashcam.DashcamDeviceDto;
import com.trackpro.dto.dashcam.DashcamEventDto;
import com.trackpro.service.DashcamService;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dashcams")
public class DashcamController {
    private final DashcamService dashcamService;

    public DashcamController(DashcamService dashcamService) { this.dashcamService = dashcamService; }

    @GetMapping
    public List<DashcamDeviceDto> list() { return dashcamService.listMine(); }

    @GetMapping("/{deviceId}/events")
    public Page<DashcamEventDto> events(@PathVariable UUID deviceId,
                                        @PageableDefault(size = 50) Pageable pageable,
                                        @RequestParam(required = false) String severity,
                                        @RequestParam(required = false) String search) {
        return dashcamService.eventsMine(deviceId, pageable, severity, search);
    }

    @PostMapping("/{deviceId}/stream/start")
    public void start(@PathVariable UUID deviceId, @RequestParam(defaultValue = "1") int channel) {
        dashcamService.startStream(deviceId, channel);
    }

    @PostMapping("/{deviceId}/stream/stop")
    public void stop(@PathVariable UUID deviceId, @RequestParam(defaultValue = "1") int channel) {
        dashcamService.stopStream(deviceId, channel);
    }

    @GetMapping(value = "/{deviceId}/stream/{channel}/live.m3u8", produces = "application/vnd.apple.mpegurl")
    public ResponseEntity<byte[]> playlist(@PathVariable UUID deviceId, @PathVariable int channel) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.apple.mpegurl"))
                .body(dashcamService.playlist(deviceId, channel));
    }

    @GetMapping(value = "/{deviceId}/stream/{channel}/{index}.ts", produces = "video/mp2t")
    public ResponseEntity<byte[]> segment(@PathVariable UUID deviceId, @PathVariable int channel, @PathVariable int index) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/mp2t"))
                .body(dashcamService.segment(deviceId, channel, index));
    }
}
