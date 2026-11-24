package com.trackpro.controller;

import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.repository.UserRepository;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/stats")
public class AdminStatsController {

    private final OrganisationRepository orgRepo;
    private final UserRepository userRepo;
    private final DeviceRepository deviceRepo;
    private final DeviceAlertRepository alertRepo;

    public AdminStatsController(OrganisationRepository orgRepo, UserRepository userRepo,
            DeviceRepository deviceRepo, DeviceAlertRepository alertRepo) {
        this.orgRepo    = orgRepo;
        this.userRepo   = userRepo;
        this.deviceRepo = deviceRepo;
        this.alertRepo  = alertRepo;
    }

    @GetMapping("/alerts")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public org.springframework.data.domain.Page<AdminAlertRow> alerts(
            @org.springframework.data.web.PageableDefault(size = 100) org.springframework.data.domain.Pageable pageable) {
        return alertRepo.findAllByOrderByAlertTimeDesc(pageable).map(alert -> {
            var device = alert.getDevice();
            String label = device == null ? null : device.getVehiclePlate() != null && !device.getVehiclePlate().isBlank() ? device.getVehiclePlate() : device.getName();
            return new AdminAlertRow(com.trackpro.telemetry.TelemetryService.toAlertDto(alert), label);
        });
    }

    /** An alert with the vehicle it belongs to, so the console never shows bare device ids. */
    public record AdminAlertRow(@com.fasterxml.jackson.annotation.JsonUnwrapped com.trackpro.dto.telemetry.DeviceAlertDto alert, String deviceName) {}

    @GetMapping
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Map<String, Object> stats() {
        long totalOrgs    = orgRepo.count();
        long activeOrgs   = orgRepo.findByStatus("Active", org.springframework.data.domain.Pageable.unpaged()).getTotalElements();
        long totalUsers   = userRepo.count();
        long totalDevices = deviceRepo.count();
        long onlineDevices = deviceRepo.countByStatus("Online");
        long totalAlerts  = alertRepo.count();
        long unackedAlerts = alertRepo.countByAcknowledgedFalse();
        var perAccount = deviceRepo.countPerOrganisation().stream()
                .map(row -> Map.of("id", row[0], "name", row[1] == null ? "Unnamed account" : row[1], "devices", row[2])).toList();

        return Map.of(
            "totalOrgs",     totalOrgs,
            "activeOrgs",    activeOrgs,
            "totalUsers",    totalUsers,
            "totalDevices",  totalDevices,
            "onlineDevices", onlineDevices,
            "totalAlerts",   totalAlerts,
            "unackedAlerts", unackedAlerts,
            "orgsWithDevices", perAccount.size(),
            "devicesPerOrganisation", perAccount
        );
    }
}
