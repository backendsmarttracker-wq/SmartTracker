package com.trackpro.controller;

import com.trackpro.dto.telemetry.DeviceAlertDto;
import com.trackpro.dto.telemetry.FuelReadingDto;
import com.trackpro.dto.telemetry.TelemetryEventDto;
import com.trackpro.exception.NotFoundException;
import org.springframework.http.ResponseEntity;
import com.trackpro.model.DeviceAlert;
import com.trackpro.model.FuelReading;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.FuelReadingRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import com.trackpro.telemetry.TelemetryService;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/telemetry")
public class TelemetryController {

    private final TelemetryEventRepository telemetryRepository;
    private final FuelReadingRepository fuelRepository;
    private final DeviceAlertRepository alertRepository;
    private final DeviceRepository deviceRepository;
    private final UserRepository userRepository;
    private final com.trackpro.service.DeviceDirectoryService directory;
    private final TelemetryService telemetryService;
    private final com.trackpro.licensing.DeviceLicenceGate licences;

    public TelemetryController(
            TelemetryEventRepository telemetryRepository,
            FuelReadingRepository fuelRepository,
            DeviceAlertRepository alertRepository,
            DeviceRepository deviceRepository,
            UserRepository userRepository,
            TelemetryService telemetryService,
            com.trackpro.licensing.DeviceLicenceGate licences,
            com.trackpro.service.DeviceDirectoryService directory
    ) {
        this.telemetryRepository = telemetryRepository;
        this.fuelRepository      = fuelRepository;
        this.alertRepository     = alertRepository;
        this.deviceRepository    = deviceRepository;
        this.userRepository      = userRepository;
        this.telemetryService    = telemetryService;
        this.licences=licences;this.directory=directory;
    }

    @GetMapping("/latest")
    public ResponseEntity<TelemetryEventDto> latest(@RequestParam UUID deviceId) {
        assertOwnsDevice(deviceId);
        licences.require(deviceId,"control");
        var latestReport = telemetryRepository.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(deviceId).orElse(null);
        var latestPosition = telemetryRepository.findLatestValidPosition(deviceId).orElse(null);
        var dto = telemetryService.composeLatestTelemetry(latestReport, latestPosition);
        return dto != null ? ResponseEntity.ok(dto) : ResponseEntity.noContent().build();
    }

    @GetMapping("/history")
    public Page<TelemetryEventDto> history(
            @RequestParam UUID deviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = 200) Pageable pageable
    ) {
        if(!from.isBefore(to)||java.time.Duration.between(from,to).compareTo(java.time.Duration.ofDays(31))>0)
            throw new com.trackpro.exception.BadRequestException("Choose a history period of at most 31 days");
        assertOwnsDevice(deviceId);
        licences.require(deviceId,"control");
        return telemetryRepository.findByDeviceIdAndEventTimeGreaterThanEqualAndEventTimeLessThanOrderByEventTimeDesc(deviceId,from,to,pageable)
                .map(telemetryService::toDtoWithLastKnownVoltage);
    }

    @GetMapping("/fuel/latest")
    public FuelReadingDto fuelLatest(@RequestParam UUID deviceId) {
        assertOwnsDevice(deviceId);
        licences.require(deviceId,"fuel");
        return fuelRepository.findTopByDeviceIdOrderByEventTimeDesc(deviceId)
                .or(() -> fuelRepository.findTopByDeviceGatewayDeviceIdOrderByEventTimeDesc(deviceId))
                .map(TelemetryController::toFuelDto)
                .orElseThrow(() -> new NotFoundException("No fuel data for device or its assigned fuel sensor"));
    }

    @GetMapping("/fuel/history")
    public List<FuelReadingDto> fuelHistory(
            @RequestParam UUID deviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue="1000") int limit
    ) {
        if(!from.isBefore(to)||java.time.Duration.between(from,to).compareTo(java.time.Duration.ofDays(31))>0||limit<1||limit>5000)throw new com.trackpro.exception.BadRequestException("Choose a period of at most 31 days and a reading limit of at most 5000");
        assertOwnsDevice(deviceId);
        licences.require(deviceId,"fuel");
        var page=org.springframework.data.domain.PageRequest.of(0,limit);
        List<FuelReading> direct = fuelRepository.findHistory(deviceId, from, to,page);
        return (direct.isEmpty() ? fuelRepository.findHistoryByGatewayDeviceId(deviceId, from, to,page) : direct).stream()
                .map(TelemetryController::toFuelDto).toList();
    }

    @GetMapping("/alerts")
    public List<DeviceAlertDto> alerts(
            @RequestParam(required = false) UUID deviceId,
            @RequestParam(defaultValue = "false") boolean unacknowledgedOnly
    ) {
        if (deviceId != null) {
            assertOwnsDevice(deviceId);
            if (unacknowledgedOnly) {
                return alertRepository.findByDeviceIdAndAcknowledgedFalseOrderByAlertTimeDesc(deviceId, Pageable.ofSize(200))
                        .stream().map(TelemetryService::toAlertDto).toList();
            }
            // Bounded like the fleet-wide list: the newest 200 alerts.
            return alertRepository.findByDeviceIdOrderByAlertTimeDesc(deviceId, Pageable.ofSize(200))
                    .stream().map(TelemetryService::toAlertDto).toList();
        }
        // No deviceId — return alerts for all of this user's devices
        UUID userId = CurrentUser.userId();
        if (userId == null) throw new com.trackpro.exception.UnauthorizedException("Authentication required");
        var user = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        var orgId = user.getOrganisation() != null ? user.getOrganisation().getId() : null;
        List<DeviceAlertDto> all = CurrentUser.isRoot()
                ? alertRepository.findAllByOrderByAlertTimeDesc(Pageable.ofSize(200)).stream().map(TelemetryService::toAlertDto).toList()
                : orgId != null
                ? alertRepository.findByDeviceOwnerOrOrgOrderByAlertTimeDesc(userId, orgId, Pageable.ofSize(200))
                        .stream().map(TelemetryService::toAlertDto).toList()
                : alertRepository.findByDeviceOwnerIdOrderByAlertTimeDesc(userId, Pageable.ofSize(200))
                        .stream().map(TelemetryService::toAlertDto).toList();
        if (unacknowledgedOnly) return all.stream().filter(a -> !a.acknowledged()).toList();
        return all;
    }

    @PatchMapping("/alerts/{alertId}/acknowledge")
    @Transactional
    public Map<String, Object> acknowledgeAlert(@PathVariable UUID alertId) {
        UUID userId = CurrentUser.userId();
        DeviceAlert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new NotFoundException("Alert not found"));
        // Acknowledging changes shared alert state, so it needs device write scope, not read scope.
        directory.require(alert.getDevice().getId(),com.trackpro.security.PlatformCapability.DEVICE_MANAGE);
        var user = userRepository.findById(userId).orElseThrow();
        alertRepository.acknowledge(alertId, user, java.time.Instant.now());
        return Map.of("acknowledged", true, "alertId", alertId);
    }

    private void assertOwnsDevice(UUID deviceId) {
        directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ);
    }

    private static FuelReadingDto toFuelDto(FuelReading f) {
        return new FuelReadingDto(f.getId(), f.getDevice().getId(),
                f.getEventTime(), f.getReceivedAt(),
                f.getFuelLevelPct(), f.getFuelLiters(), f.getTemperatureC(), f.getTankId(),
                f.getRawLevel(), f.getSensorBatteryMv(), f.getSensorMac());
    }

}
