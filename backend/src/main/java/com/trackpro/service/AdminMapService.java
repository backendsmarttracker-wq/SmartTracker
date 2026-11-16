package com.trackpro.service;

import com.trackpro.dto.admin.AdminMapObjectDto;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class AdminMapService {

    private final DeviceRepository deviceRepository;
    private final TelemetryEventRepository telemetryRepository;

    public AdminMapService(DeviceRepository deviceRepository, TelemetryEventRepository telemetryRepository) {
        this.deviceRepository = deviceRepository;
        this.telemetryRepository = telemetryRepository;
    }

    @Transactional
    public List<AdminMapObjectDto> snapshot() {
        var devices = deviceRepository.findAll();
        if (devices.isEmpty()) return List.of();

        List<UUID> deviceIds = devices.stream().map(device -> device.getId()).toList();
        Map<UUID, TelemetryEvent> reports = telemetryRepository.findLatestReportsForDevices(deviceIds).stream()
                .collect(Collectors.toMap(event -> event.getDevice().getId(), Function.identity(),
                        (first, ignored) -> first));
        Map<UUID, TelemetryEvent> positions = telemetryRepository.findLatestForDevices(deviceIds).stream()
                .collect(Collectors.toMap(event -> event.getDevice().getId(), Function.identity(),
                        (first, ignored) -> first));
        Instant now = Instant.now();

        return devices.stream().map(device -> {
            TelemetryEvent report = reports.get(device.getId());
            TelemetryEvent position = positions.get(device.getId());
            TelemetryEvent state = report != null && report.getLatitude() != null ? report : position;
            Instant lastReportedAt = report == null ? null : report.getReceivedAt();
            String liveStatus = liveStatus(report, state, now);
            return new AdminMapObjectDto(
                    device.getId(), device.getName(), device.getImei(), device.getVehiclePlate(),
                    device.getDeviceType(), device.getObjectIcon(), device.getStatus(), liveStatus,
                    device.getOrganisation() == null ? null : device.getOrganisation().getId(),
                    device.getOrganisation() == null ? null : device.getOrganisation().getName(),
                    device.getOwner() == null ? null : device.getOwner().getId(),
                    device.getOwner() == null ? null : device.getOwner().getDisplayName(),
                    position == null ? null : position.getLatitude(),
                    position == null ? null : position.getLongitude(),
                    state == null ? null : state.getSpeedKph(),
                    state == null ? null : state.getHeadingDeg(),
                    state == null ? null : state.getIgnition(),
                    report == null ? null : report.getVoltageMv(),
                    state == null ? null : state.getSatellites(),
                    position == null ? null : position.getEventTime(), lastReportedAt);
        }).toList();
    }

    private static String liveStatus(TelemetryEvent report, TelemetryEvent state, Instant now) {
        if (report == null || report.getReceivedAt() == null) return "NO_DATA";
        long ageMinutes = Math.max(0, Duration.between(report.getReceivedAt(), now).toMinutes());
        if (ageMinutes >= 30) return "OFFLINE";
        if (ageMinutes >= 5) return "DELAYED";
        if (state != null && state.getSpeedKph() != null && state.getSpeedKph() >= 3) return "MOVING";
        if (state != null && Boolean.TRUE.equals(state.getIgnition())) return "IDLING";
        return "STOPPED";
    }
}
