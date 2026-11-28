package com.trackpro.service;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.exception.BadRequestException;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.security.AuditTrail;
import com.trackpro.security.CurrentUser;
import com.trackpro.security.PlatformCapability;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Swaps the tracker fitted to a vehicle (a faulty or upgraded unit) without losing the vehicle: its trips, alerts,
 * fuel history, licence, groups, rules and reports stay. The old IMEI stops resolving immediately and is free for
 * another vehicle; the new tracker's first report continues the same history.
 */
@Service
public class TrackerReplacementService {
    public record Request(String imei, String model, String protocol) {}

    private final DeviceDirectoryService directory;
    private final DeviceRepository devices;
    private final TelemetryEventRepository telemetry;
    private final JdbcTemplate jdbc;
    private final AuditTrail audit;

    public TrackerReplacementService(DeviceDirectoryService directory, DeviceRepository devices, TelemetryEventRepository telemetry, JdbcTemplate jdbc, AuditTrail audit) {
        this.directory = directory; this.devices = devices; this.telemetry = telemetry; this.jdbc = jdbc; this.audit = audit;
    }

    /** True while the gateway carries the vehicle; a stale, inactive enrolment belonged to the old unit and is removed. */
    private boolean gatewayEnrolled(UUID id) {
        try {
            Integer active = jdbc.queryForObject("SELECT count(*) FROM tracking_gateway_devices WHERE device_id=? AND (enabled OR pending_native)", Integer.class, id);
            if (active != null && active > 0) return true;
            jdbc.update("DELETE FROM tracking_gateway_devices WHERE device_id=?", id);
            return false;
        } catch (org.springframework.jdbc.BadSqlGrammarException absent) {
            return false; // the gateway schema is not installed (tracking gateway not deployed)
        }
    }

    @Transactional
    public DeviceDto replace(UUID id, Request request) {
        var device = directory.require(id, PlatformCapability.DEVICE_MANAGE);
        String imei = request == null || request.imei() == null ? "" : request.imei().trim();
        if (!imei.matches("\\d{10,20}")) throw new BadRequestException("Enter the new tracker's IMEI: 10 to 20 digits");
        if (imei.equals(device.getImei())) throw new BadRequestException("This tracker is already fitted to the vehicle");
        if (devices.existsByImei(imei)) throw new BadRequestException("That IMEI is already registered to another vehicle");
        if (gatewayEnrolled(id))
            throw new BadRequestException("This vehicle reports through the tracking gateway. Prepare native intake on its Tracking intake card, then replace the tracker");

        if (device.hasHardwareOdometer()) {
            // Keep the dashboard reading: the new unit's own odometer is aligned on its first report.
            Long hardware = telemetry.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(id).map(com.trackpro.model.TelemetryEvent::getOdometerM).orElse(null);
            long offset = device.getOdometerOffsetM() == null ? 0L : device.getOdometerOffsetM();
            if (hardware != null && !device.isOdometerCalibrationPending()) device.setOdometerOffsetM(hardware + offset);
            device.setOdometerCalibrationPending(true);
        }
        device.setImei(imei);
        if (request.model() != null && !request.model().isBlank()) device.setModel(request.model().trim().substring(0, Math.min(128, request.model().trim().length())));
        if (request.protocol() != null && !request.protocol().isBlank()) device.setProtocol(request.protocol().trim());
        devices.saveAndFlush(device);
        audit.action(AuditTrail.Event.DEVICE_CHANGE, CurrentUser.userId(), id, 200, "TRACKER_REPLACED");
        return DeviceService.toDto(device);
    }
}
