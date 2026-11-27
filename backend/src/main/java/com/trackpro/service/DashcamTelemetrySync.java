package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.telemetry.DeviceFrame;
import com.trackpro.telemetry.TelemetryService;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DashcamTelemetrySync {
    private static final Logger log = LoggerFactory.getLogger(DashcamTelemetrySync.class);
    private final DeviceRepository deviceRepository;
    private final TraccarDashcamClient traccar;
    private final TelemetryService telemetryService;
    private final ConcurrentMap<String, Instant> lastSynced = new ConcurrentHashMap<>();

    public DashcamTelemetrySync(DeviceRepository deviceRepository,
                                TraccarDashcamClient traccar,
                                TelemetryService telemetryService) {
        this.deviceRepository = deviceRepository;
        this.traccar = traccar;
        this.telemetryService = telemetryService;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.mettax.MettaConnections mettaConnections;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Value("${trackpro.gateway.enabled:false}") private boolean gatewayEnabled;

    @Scheduled(fixedDelayString = "${trackpro.dashcam.streaming.sync-interval-ms:5000}")
    public void sync() {
        if (!traccar.enabled()) return;
        for (var device : deviceRepository.findByDeviceTypeIgnoreCase("Dashcam")) {
            if(gatewayEnabled&&Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM tracking_gateway_devices WHERE device_id=? AND activated_at IS NOT NULL)",Boolean.class,device.getId())))continue;
            if (mettaConnections != null && mettaConnections.online(device.getId())) continue;
            try {
                long providerId = traccar.ensureDevice(
                        DashcamService.gatewayUniqueId(device), device.getName(), device.getModel());
                JsonNode positions = traccar.latestPositions(providerId);
                if (positions == null || !positions.isArray() || positions.isEmpty()) continue;
                JsonNode position = positions.get(positions.size() - 1);
                Instant fixTime = instant(position, "deviceTime");
                if (!position.hasNonNull("deviceTime")) fixTime = instant(position, "fixTime");
                Instant previous = lastSynced.get(device.getImei());
                if (previous != null && !fixTime.isAfter(previous)) continue;
                JsonNode attributes = position.path("attributes");
                telemetryService.ingestTelemetry(DeviceFrame.builder()
                        .imei(device.getImei())
                        .powerCut(com.trackpro.telemetry.HardwareSignals.powerCut(attributes))
                        .alarm(com.trackpro.telemetry.HardwareSignals.alarm(attributes))
                        .gpsFix(com.trackpro.telemetry.HardwareSignals.gpsFix(position))
                        .eventTime(fixTime)
                        .latitude(nullableDouble(position, "latitude"))
                        .longitude(nullableDouble(position, "longitude"))
                        .altitudeM(nullableDouble(position, "altitude"))
                        .speedKph(position.hasNonNull("speed") ? position.get("speed").asDouble() * 1.852 : null)
                        .headingDeg(nullableDouble(position, "course"))
                        .ignition(attributes.has("ignition") ? attributes.get("ignition").asBoolean() : null)
                        .satellites(attributes.path("sat").isIntegralNumber() ? attributes.get("sat").asInt() : null)
                        .voltageMv(voltageMv(attributes))
                        .rawPayload(position.toString())
                        .build());
                lastSynced.put(device.getImei(), fixTime);
            } catch (Exception exception) {
                log.warn("Dashcam sync failed for IMEI={} cameraId={}: {}", device.getImei(),
                        DashcamService.gatewayUniqueId(device), exception.getMessage());
            }
        }
    }

    private static Instant instant(JsonNode node, String field) {
        try { return Instant.parse(node.path(field).asText()); } catch (Exception ignored) { return Instant.now(); }
    }

    private static Double nullableDouble(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asDouble() : null;
    }

    private static Integer voltageMv(JsonNode attributes) {
        if (attributes.hasNonNull("power")) return (int) Math.round(attributes.get("power").asDouble() * 1000);
        if (attributes.hasNonNull("battery")) return (int) Math.round(attributes.get("battery").asDouble() * 1000);
        return null;
    }
}
