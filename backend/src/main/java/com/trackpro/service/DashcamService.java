package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.trackpro.dto.dashcam.DashcamDeviceDto;
import com.trackpro.dto.dashcam.DashcamEventDto;
import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.model.DashcamEvent;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DashcamEventRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.security.CurrentUser;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
public class DashcamService {
    private static final Logger log = LoggerFactory.getLogger(DashcamService.class);
    private final DeviceRepository deviceRepository;
    private final DashcamEventRepository eventRepository;
    private final UserRepository userRepository;
    private final TraccarDashcamClient traccar;
    private final TelemetryEventRepository telemetryRepository;
    private final com.trackpro.security.TenantAccess tenantAccess;
    private final com.trackpro.licensing.DeviceLicenceGate licences;

    public DashcamService(DeviceRepository deviceRepository,
                          DashcamEventRepository eventRepository,
                          UserRepository userRepository,
                          TraccarDashcamClient traccar,
                          TelemetryEventRepository telemetryRepository,
                          com.trackpro.security.TenantAccess tenantAccess,
                          com.trackpro.licensing.DeviceLicenceGate licences) {
        this.deviceRepository = deviceRepository;
        this.eventRepository = eventRepository;
        this.userRepository = userRepository;
        this.traccar = traccar;
        this.telemetryRepository = telemetryRepository;
        this.tenantAccess=tenantAccess;this.licences=licences;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.mettax.MettaConnections mettaConnections;
    @org.springframework.beans.factory.annotation.Value("${TRACKPRO_SERVER_HOST:api.smarttracker.cloud}")
    private String mediaHost;
    @org.springframework.beans.factory.annotation.Value("${trackpro.mettax.media-port:5018}")
    private int mettaMediaPort;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate videoJdbc;

    private void requireLegacyStream(UUID deviceId) {
        if (videoJdbc != null && videoJdbc.queryForObject("SELECT count(*) FROM video_recorders WHERE device_id=?", Integer.class, deviceId) > 0)
            throw new BadRequestException("Use the managed Video Hub player for this recorder");
    }

    public List<DashcamDeviceDto> listMine() {
        UUID userId = CurrentUser.userId();
        // Root has no own account: it sees every live dashcam, matching the Video hub counts.
        if (tenantAccess.resolve().root()) return deviceRepository.findByDeviceTypeIgnoreCase("dashcam").stream()
                .filter(device -> device.getArchivedAt() == null)
                .sorted(java.util.Comparator.comparing(DeviceEntity::getName, String.CASE_INSENSITIVE_ORDER))
                .map(this::toDeviceDto).toList();
        var user = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        UUID orgId = user.getOrganisation() == null
                ? UUID.fromString("00000000-0000-0000-0000-000000000000")
                : user.getOrganisation().getId();
        return deviceRepository.findAccessibleDashcams(userId, orgId).stream().map(this::toDeviceDto).toList();
    }

    public Page<DashcamEventDto> eventsMine(UUID deviceId, Pageable pageable) {
        requireLicensedDashcam(deviceId);
        return eventRepository.findByDeviceIdOrderByEventTimeDesc(deviceId, pageable).map(DashcamService::toEventDto);
    }

    private static final java.util.regex.Pattern SEVERITY = java.util.regex.Pattern.compile("^[A-Z_]{1,32}$");

    /**
     * Server-side severity and text filtering so paging, totals and exports describe every matching event,
     * not one page. {@code severity} is a comma list (e.g. HIGH,CRITICAL); {@code search} matches the event
     * type (underscores read as spaces) or the severity, case-insensitively.
     */
    public Page<DashcamEventDto> eventsMine(UUID deviceId, Pageable pageable, String severity, String search) {
        if (pageable.isPaged() && (pageable.getPageSize() > 200 || pageable.getOffset() > 1_000_000))
            throw new BadRequestException("Choose at most 200 events per page");
        var severities = new java.util.TreeSet<String>();
        if (severity != null) for (String part : severity.split(",")) {
            String value = part.trim().toUpperCase(java.util.Locale.ROOT);
            if (value.isEmpty()) continue;
            if (!SEVERITY.matcher(value).matches() || severities.size() >= 10) throw new BadRequestException("Choose valid event severities");
            severities.add(value);
        }
        String needle = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        if (needle.length() > 100) throw new BadRequestException("Search at most 100 characters");
        if (severities.isEmpty() && needle.isEmpty()) return eventsMine(deviceId, pageable);
        requireLicensedDashcam(deviceId);
        String pattern = "%" + needle.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return eventRepository.findFiltered(deviceId, severities.isEmpty(), severities.isEmpty() ? java.util.Set.of("") : severities, pattern, pageable)
                .map(DashcamService::toEventDto);
    }

    public void startStream(UUID deviceId, int channel) {
        DeviceEntity device = requireLicensedDashcam(deviceId);
        requireLegacyStream(deviceId);
        int selected = validChannel(channel);
        if (mettaConnections != null && mettaConnections.online(deviceId)) {
            providerId(device); // Register the same terminal with the media gateway before media arrives.
            if (mediaHost == null || mediaHost.isBlank()) throw new BadRequestException("The public media host is not configured");
            byte[] body = new com.trackpro.mettax.MettaCodec.Writer().string8(mediaHost).u16(mettaMediaPort).u16(0).u8(selected).u8(0).u8(1).array();
            mettaConnections.send(deviceId, 0x9101, mettaConnections.sequence(deviceId), body);
        } else traccar.start(providerId(device), selected);
    }

    public void stopStream(UUID deviceId, int channel) {
        DeviceEntity device = requireAccessibleDashcam(deviceId);
        requireLegacyStream(deviceId);
        int selected = validChannel(channel);
        if (mettaConnections != null && mettaConnections.online(deviceId)) {
            mettaConnections.send(deviceId, 0x9102, mettaConnections.sequence(deviceId), new byte[] {(byte) selected, 0, 0, 0});
        } else traccar.stop(providerId(device), selected);
    }

    public byte[] playlist(UUID deviceId, int channel) {
        DeviceEntity device = requireLicensedDashcam(deviceId);
        requireLegacyStream(deviceId);
        return traccar.playlist(providerId(device), validChannel(channel));
    }

    public byte[] segment(UUID deviceId, int channel, int index) {
        DeviceEntity device = requireLicensedDashcam(deviceId);
        requireLegacyStream(deviceId);
        if (index < 0) throw new BadRequestException("Invalid stream segment");
        return traccar.segment(providerId(device), validChannel(channel), index);
    }

    @Transactional
    public void ingestMqttEvent(String imei, JsonNode json) {
        DeviceEntity device = deviceRepository.findByImei(imei).orElseThrow(() -> new NotFoundException("Dashcam not registered"));
        if (!"dashcam".equalsIgnoreCase(device.getDeviceType())) {
            throw new BadRequestException("Device is not assigned as a dashcam");
        }

        DashcamEvent event = new DashcamEvent();
        event.setDevice(device);
        event.setEventTime(parseInstant(json, "ts"));
        event.setEventType(text(json, "event_type", "DEVICE_STATUS"));
        event.setSeverity(text(json, "severity", "INFO"));
        event.setLatitude(number(json, "lat"));
        event.setLongitude(number(json, "lon"));
        event.setSpeedKph(number(json, "speed"));
        event.setClipUrl(text(json, "clip_url", null));
        event.setThumbnailUrl(text(json, "thumbnail_url", null));
        event.setMetadata(json.toString());
        eventRepository.save(event);
    }

    public DeviceEntity requireAccessibleDashcam(UUID deviceId) {
        DeviceEntity device = tenantAccess.device(deviceId);
        if (!"dashcam".equalsIgnoreCase(device.getDeviceType())) throw new NotFoundException("Dashcam not found");
        return device;
    }
    public DeviceEntity requireLicensedDashcam(UUID deviceId){var device=requireAccessibleDashcam(deviceId);licences.require(deviceId,"video");return device;}


    public void requireStationaryForRelay(UUID id) {
        var latest = telemetryRepository.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(id)
                .orElseThrow(() -> new BadRequestException("Relay control needs a recent stationary GPS report"));
        Instant now = Instant.now();
        boolean gps = latest.getSatellites() != null && latest.getSatellites() > 3;
        String raw = latest.getRawPayload();
        if (raw != null && raw.stripLeading().startsWith("{")) {
            try {
                var state = new com.fasterxml.jackson.databind.ObjectMapper().readTree(raw);
                if ("mettax".equals(state.path("source").asText())) {
                    gps = (state.path("statusFlags").asLong() & 2) != 0 && state.path("deviceTimeKnown").asBoolean(false);
                } else {
                    Boolean reportedFix = com.trackpro.telemetry.HardwareSignals.gpsFix(state);
                    if (reportedFix != null) gps = reportedFix;
                }
            } catch (java.io.IOException invalid) { gps = false; }
        }
        if (!gps || latest.getLatitude() == null || latest.getLongitude() == null
                || latest.getReceivedAt() == null || latest.getEventTime() == null
                || latest.getReceivedAt().isBefore(now.minusSeconds(120))
                || latest.getEventTime().isBefore(now.minusSeconds(120))
                || latest.getEventTime().isAfter(now.plusSeconds(30))
                || latest.getSpeedKph() == null || !Double.isFinite(latest.getSpeedKph()) || latest.getSpeedKph() != 0) {
            throw new BadRequestException("Relay control requires a fresh valid GPS fix confirming the vehicle is stopped");
        }
    }

    private long providerId(DeviceEntity device) {
        return traccar.ensureDevice(gatewayUniqueId(device), device.getName(), device.getModel());
    }

    private static int validChannel(int channel) {
        if (channel < 1 || channel > 37) throw new BadRequestException("Camera channel must be between 1 and 37");
        return channel;
    }

    private DashcamDeviceDto toDeviceDto(DeviceEntity device) {
        DashcamEvent latest = eventRepository.findFirstByDeviceIdOrderByEventTimeDesc(device.getId()).orElse(null);
        Instant telemetrySeen = telemetryRepository.findTopByDeviceIdOrderByReceivedAtDesc(device.getId())
                .map(event -> event.getReceivedAt()).orElse(null);
        Instant cameraSeen = latest == null ? null : latest.getReceivedAt();
        Instant lastSeen = cameraSeen == null || telemetrySeen != null && telemetrySeen.isAfter(cameraSeen)
                ? telemetrySeen : cameraSeen;
        boolean nativeOnline = mettaConnections != null && mettaConnections.online(device.getId());
        boolean online = nativeOnline || lastSeen != null && Duration.between(lastSeen, Instant.now()).toMinutes() < 5;
        try {
            var gatewayState = traccar.deviceState(gatewayUniqueId(device), device.getName(), device.getModel());
            online = gatewayState.online() || online;
            if (gatewayState.lastUpdate() != null
                    && (lastSeen == null || gatewayState.lastUpdate().isAfter(lastSeen))) {
                lastSeen = gatewayState.lastUpdate();
            }
        } catch (Exception exception) {
            log.warn("Could not read dashcam gateway status for cameraId={}: {}",
                    gatewayUniqueId(device), exception.getMessage());
        }
        boolean provisioned = hasText(device.getImei()) && hasText(device.getSerialNo())
                && hasText(device.getManufacturer()) && hasText(device.getModel());
        return new DashcamDeviceDto(device.getId(), device.getImei(), device.getName(), device.getVehiclePlate(),
                device.getManufacturer(), device.getModel(), device.getSerialNo(),
                device.getGatewayDevice() == null ? null : device.getGatewayDevice().getId(),
                device.getGatewayDevice() == null ? null : device.getGatewayDevice().getName(),
                device.getStatus(), provisioned,
                online, lastSeen, latest == null ? null : toEventDto(latest));
    }

    private static DashcamEventDto toEventDto(DashcamEvent event) {
        return new DashcamEventDto(event.getId(), event.getEventTime(), event.getEventType(), event.getSeverity(),
                event.getLatitude(), event.getLongitude(), event.getSpeedKph(), event.getClipUrl(),
                event.getThumbnailUrl(), event.getMetadata());
    }

    private static Instant parseInstant(JsonNode json, String field) {
        if (json.hasNonNull(field)) {
            try { return Instant.parse(json.get(field).asText()); } catch (Exception ignored) { }
        }
        return Instant.now();
    }

    private static String text(JsonNode json, String field, String fallback) {
        return json.hasNonNull(field) && !json.get(field).asText().isBlank() ? json.get(field).asText() : fallback;
    }

    private static Double number(JsonNode json, String field) {
        return json.hasNonNull(field) && json.get(field).isNumber() ? json.get(field).asDouble() : null;
    }

    private static boolean hasText(String value) { return value != null && !value.isBlank(); }

    static String gatewayUniqueId(DeviceEntity device) {
        return DashcamIdentity.providerUniqueId(device);
    }
}
