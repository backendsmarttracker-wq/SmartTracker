package com.trackpro.controller;

import com.trackpro.sms.SmsService;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.FleetRecordRepository;
import com.trackpro.repository.UserRepository;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/platform")
public class AdminPlatformController {

    private final SmsService smsService;
    private final FleetRecordRepository records;
    private final DeviceRepository devices;
    private final UserRepository users;
    private final DataSource dataSource;

    public AdminPlatformController(SmsService smsService, FleetRecordRepository records,
                                   DeviceRepository devices, UserRepository users, DataSource dataSource) {
        this.smsService = smsService;
        this.records = records;
        this.devices = devices;
        this.users = users;
        this.dataSource = dataSource;
    }

    @GetMapping("/settings/sms-provider")
    public Map<String, String> getSmsProvider() {
        return Map.of("provider", smsService.getActiveProviderName());
    }

    @PatchMapping("/settings/sms-provider")
    public ResponseEntity<Map<String, String>> switchSmsProvider(@RequestBody Map<String, String> body) {
        String provider = body.get("provider");
        if (provider == null || provider.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "provider field is required"));
        }
        try {
            smsService.switchProvider(provider);
            return ResponseEntity.ok(Map.of("provider", provider, "message", "SMS provider switched successfully"));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        boolean database = false;
        try (var connection = dataSource.getConnection()) { database = connection.isValid(2); }
        catch (Exception ignored) { }
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime();
        return Map.of("status", database ? "UP" : "DEGRADED", "database", database ? "UP" : "DOWN",
                "devices", devices.count(), "users", users.count(), "uptimeMs", uptime,
                "checkedAt", Instant.now().toString(), "smsProvider", smsService.getActiveProviderName());
    }

    /** Paged audit log (newest first, at most 200 a page), optionally filtered by action text. */
    @GetMapping("/audit-log")
    public org.springframework.data.domain.Page<Map<String, Object>> auditLog(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "50") int size,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "") String search) {
        var pageable = org.springframework.data.domain.PageRequest.of(Math.max(0, page), Math.min(200, Math.max(1, size)));
        String term = search.trim();
        return records.findByRecordTypeAndNameContainingIgnoreCaseOrderByUpdatedAtDesc("AUDIT", term.length() > 200 ? term.substring(0, 200) : term, pageable)
                .map(record -> Map.<String, Object>of("id", record.getId(), "action", record.getName(),
                        "details", record.getPayload(), "createdAt", record.getCreatedAt()));
    }

    @GetMapping("/support-tickets")
    public List<Map<String, Object>> supportTickets() {
        return records.findByRecordTypeOrderByUpdatedAtDesc("SUPPORT_TICKET").stream()
                .map(record -> Map.<String, Object>of("id", record.getId(), "subject", record.getName(),
                        "details", record.getPayload(), "active", record.isActive(), "updatedAt", record.getUpdatedAt())).toList();
    }
}
