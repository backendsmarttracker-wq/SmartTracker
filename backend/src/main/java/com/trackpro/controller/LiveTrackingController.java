package com.trackpro.controller;

import com.trackpro.dto.telemetry.DeviceAlertDto;
import com.trackpro.dto.telemetry.TelemetryEventDto;
import com.trackpro.dto.telemetry.FuelReadingDto;
import com.trackpro.exception.NotFoundException;
import com.trackpro.exception.UnauthorizedException;
import com.trackpro.model.DeviceAlert;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.GeofenceEntity;
import com.trackpro.model.FuelReading;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceAlertRepository;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.GeofenceRepository;
import com.trackpro.repository.FuelReadingRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import com.trackpro.telemetry.TelemetryService;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.security.PlatformCapability;
import com.trackpro.licensing.DeviceLicenceGate;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/live-tracking")
@org.springframework.transaction.annotation.Transactional(readOnly=true)
public class LiveTrackingController {

    private final DeviceRepository deviceRepository;
    private final TelemetryEventRepository telemetryRepository;
    private final DeviceAlertRepository alertRepository;
    private final GeofenceRepository geofenceRepository;
    private final FuelReadingRepository fuelRepository;
    private final UserRepository userRepository;
    private final TelemetryService telemetryService;
    private final DeviceDirectoryService directory;
    private final DeviceLicenceGate licences;

    public LiveTrackingController(
            DeviceRepository deviceRepository,
            TelemetryEventRepository telemetryRepository,
            DeviceAlertRepository alertRepository,
            GeofenceRepository geofenceRepository,
            FuelReadingRepository fuelRepository,
            UserRepository userRepository,
            TelemetryService telemetryService,
            DeviceDirectoryService directory,
            DeviceLicenceGate licences
    ) {
        this.deviceRepository = deviceRepository;
        this.telemetryRepository = telemetryRepository;
        this.alertRepository = alertRepository;
        this.geofenceRepository = geofenceRepository;
        this.fuelRepository = fuelRepository;
        this.userRepository = userRepository;
        this.telemetryService = telemetryService;
        this.directory = directory;
        this.licences = licences;
    }

    @GetMapping("/objects")
    public List<LiveObjectDto> objects() {
        return objectsPage(null,200,"",null,null).content();
    }

    public record ObjectPage(List<LiveObjectDto> content,String nextCursor,boolean hasMore,Instant asOf,LiveObjectDto focused){}
    @GetMapping("/objects/page")
    public ObjectPage objectsPage(@RequestParam(required=false) String after,@RequestParam(defaultValue="100") int limit,
            @RequestParam(defaultValue="") String search,@RequestParam(required=false) List<UUID> organisationId,
            @RequestParam(required=false) UUID deviceId){
        var page=directory.cursor(after,limit,search,organisationId,"vehicles");
        var ids=page.content().stream().map(com.trackpro.dto.device.DeviceDto::id).toList();
        var permitted=licences.permitted(ids,"control");
        var content=compose(directory.selectedRows(ids.stream().filter(permitted::contains).toList(),organisationId));
        LiveObjectDto focused=null;
        if(deviceId!=null){
            // The cursor selection is validated independently of direct object access.
            var device=directory.require(deviceId,PlatformCapability.DEVICE_READ);
            if(organisationId!=null&&!organisationId.contains(device.getOrganisation()==null?null:device.getOrganisation().getId()))throw new NotFoundException("Device not found in selected accounts");
            if(licences.permits(deviceId,"control"))focused=compose(List.of(device)).stream().findFirst().orElse(null);
        }
        return new ObjectPage(content,page.nextCursor(),page.hasMore(),page.asOf(),focused);
    }

    private List<LiveObjectDto> compose(List<DeviceEntity> devices){
        if (devices.isEmpty()) return List.of();
        List<UUID> deviceIds = devices.stream().map(DeviceEntity::getId).toList();
        var fuelAllowed=licences.permitted(deviceIds,"fuel");
        var videoAllowed=licences.permitted(deviceIds,"video");
        Map<UUID, TelemetryEvent> latestReports = telemetryRepository.findLatestReportsForDevices(deviceIds).stream()
                .collect(Collectors.toMap(t -> t.getDevice().getId(), Function.identity(), (left, right) -> left));
        Map<UUID, TelemetryEvent> latestPositions = telemetryRepository.findLatestForDevices(deviceIds).stream()
                .collect(Collectors.toMap(t -> t.getDevice().getId(), Function.identity(), (left, right) -> left));
        Map<UUID, TelemetryEventDto> latestByDevice = devices.stream()
                .filter(d -> latestReports.containsKey(d.getId()) || latestPositions.containsKey(d.getId()))
                .map(d -> Map.entry(d.getId(), telemetryService.composeLatestTelemetry(
                        latestReports.get(d.getId()), latestPositions.get(d.getId()))))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<UUID, FuelReadingDto> latestFuelByDevice = (fuelAllowed.isEmpty()?List.<FuelReading>of():fuelRepository.findLatestForGatewayDevices(fuelAllowed.stream().toList())).stream()
                .filter(f -> f.getDevice().getGatewayDevice() != null && fuelAllowed.contains(f.getDevice().getGatewayDevice().getId()) && java.util.Objects.equals(f.getDevice().getOrganisation(),f.getDevice().getGatewayDevice().getOrganisation()))
                .collect(Collectors.toMap(
                        f -> f.getDevice().getGatewayDevice().getId(),
                        LiveTrackingController::toFuelDto,
                        (left, right) -> left
                ));
        Map<UUID, DashcamSummaryDto> assignedDashcams = (videoAllowed.isEmpty()?List.<DeviceEntity>of():deviceRepository
                .findByGatewayDeviceIdInAndDeviceTypeIgnoreCase(videoAllowed.stream().toList(), "dashcam")).stream()
                .filter(d -> d.getGatewayDevice() != null && videoAllowed.contains(d.getGatewayDevice().getId()) && java.util.Objects.equals(d.getOrganisation(),d.getGatewayDevice().getOrganisation()))
                .collect(Collectors.toMap(
                        d -> d.getGatewayDevice().getId(),
                        LiveTrackingController::toDashcamSummary,
                        (left, right) -> left
                ));

        return devices.stream()
                .map(d -> new LiveObjectDto(
                        d.getId(),
                        d.getName(),
                        d.getImei(),
                        d.getVehiclePlate(),
                        d.getStatus(),
                        d.getActivationStatus(),
                        d.getObjectIcon(),
                        latestByDevice.get(d.getId()),
                        latestFuelByDevice.get(d.getId()),
                        "dashcam".equalsIgnoreCase(d.getDeviceType()) && videoAllowed.contains(d.getId())
                                ? toDashcamSummary(d)
                                : assignedDashcams.get(d.getId()),
                        d.getDeviceType(),
                        d.getOrganisation()==null?null:d.getOrganisation().getId(),
                        d.getOrganisation()==null?null:d.getOrganisation().getName()
                ))
                .toList();
    }

    @GetMapping("/notifications")
    public List<DeviceAlertDto> notifications(
            @RequestParam(required = false) UUID deviceId,
            @RequestParam(required = false) List<UUID> organisationId,
            @RequestParam(defaultValue = "50") int limit
    ) {
        int size = boundedLimit(limit);
        if (deviceId != null) {
            directory.validateSelection(organisationId);
            assertDeviceAccess(deviceId);
            selectedAccount(deviceId,organisationId);
            return alertRepository.findByDeviceIdOrderByAlertTimeDesc(deviceId, PageRequest.of(0, size))
                    .stream().map(TelemetryService::toAlertDto).toList();
        }

        var ids=accessibleDevices(organisationId).stream().map(DeviceEntity::getId).toList();
        if(ids.isEmpty())return List.of();
        List<DeviceAlert> alerts=alertRepository.findByDeviceIdInOrderByAlertTimeDesc(ids,PageRequest.of(0,size));
        return alerts.stream().map(TelemetryService::toAlertDto).toList();
    }

    @GetMapping("/history")
    public List<TelemetryEventDto> history(
            @RequestParam(required = false) UUID deviceId,
            @RequestParam(required = false) List<UUID> organisationId,
            @RequestParam(defaultValue = "80") int limit
    ) {
        int size = boundedLimit(limit);
        if (deviceId != null) {
            directory.validateSelection(organisationId);
            assertDeviceAccess(deviceId);
            selectedAccount(deviceId,organisationId);
            licences.require(deviceId,"history");
            return telemetryRepository.findByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(deviceId, PageRequest.of(0, size))
                    .stream().map(telemetryService::toDtoWithLastKnownVoltage).toList();
        }

        List<UUID> deviceIds = accessibleDevices(organisationId).stream().map(DeviceEntity::getId).toList();
        var permitted=licences.permitted(deviceIds,"history");deviceIds=deviceIds.stream().filter(permitted::contains).toList();
        if (deviceIds.isEmpty()) return List.of();
        return telemetryRepository.findRecentForDevices(deviceIds, PageRequest.of(0, size))
                .stream().map(telemetryService::toDtoWithLastKnownVoltage).toList();
    }

    @GetMapping("/geofences")
    public List<LiveGeofenceDto> geofences() {
        UUID orgId = currentUserContext().organisationId();
        if (orgId == null) return List.of();
        return geofenceRepository.findByOrganisationIdAndActiveTrue(orgId).stream()
                .map(LiveTrackingController::toGeofenceDto)
                .toList();
    }

    @GetMapping("/landmarks")
    public List<LiveGeofenceDto> landmarks() {
        UUID orgId = currentUserContext().organisationId();
        if (orgId == null) return List.of();
        return geofenceRepository.findByOrganisationIdAndActiveTrue(orgId).stream()
                .filter(LiveTrackingController::isLandmark)
                .map(LiveTrackingController::toGeofenceDto)
                .toList();
    }

    private List<DeviceEntity> accessibleDevices(List<UUID> selected) {
        var page=directory.cursor(null,200,"",selected,"vehicles");
        var ids=page.content().stream().map(com.trackpro.dto.device.DeviceDto::id).toList();
        var allowed=licences.permitted(ids,"control");
        return directory.selectedRows(ids.stream().filter(allowed::contains).toList(),selected);
    }

    private void assertDeviceAccess(UUID deviceId) {
        directory.require(deviceId,PlatformCapability.DEVICE_READ);
        licences.require(deviceId,"control");
    }
    private void selectedAccount(UUID id,List<UUID> selected){
        if(selected==null)return;
        var device=directory.require(id,PlatformCapability.DEVICE_READ);
        if(!selected.contains(device.getOrganisation()==null?null:device.getOrganisation().getId()))throw new NotFoundException("Device not found in selected accounts");
    }

    private UserContext currentUserContext() {
        UUID userId = CurrentUser.userId();
        if (userId == null) throw new UnauthorizedException("Authentication required");
        var user = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        UUID orgId = user.getOrganisation() != null ? user.getOrganisation().getId() : null;
        return new UserContext(userId, orgId);
    }

    private static int boundedLimit(int limit) {
        return Math.max(1, Math.min(limit, 200));
    }

    private static boolean isLandmark(GeofenceEntity geofence) {
        Function<String, String> normalize = value -> value == null ? "" : value.toLowerCase(Locale.ROOT);
        String category = normalize.apply(geofence.getCategory());
        String tags = normalize.apply(geofence.getTagsJson());
        String name = normalize.apply(geofence.getName());
        return category.contains("landmark") || tags.contains("landmark") || name.contains("landmark");
    }

    private static LiveGeofenceDto toGeofenceDto(GeofenceEntity g) {
        return new LiveGeofenceDto(
                g.getId(),
                g.getName(),
                g.getGeofenceType().name(),
                g.getSeverity().name(),
                g.getGeometryJson(),
                g.getCenterLat(),
                g.getCenterLng(),
                g.getRadiusM(),
                g.getLocation(),
                g.getCategory(),
                g.getTagsJson(),
                g.isActive(),
                g.getCreatedAt(),
                g.getUpdatedAt()
        );
    }

    public record UserContext(UUID userId, UUID organisationId) {}

    public record LiveObjectDto(
            UUID id,
            String name,
            String imei,
            String vehiclePlate,
            String status,
            String activationStatus,
            String objectIcon,
            TelemetryEventDto latestTelemetry,
            FuelReadingDto latestFuel,
            DashcamSummaryDto dashcam,
            String deviceType,
            UUID organisationId,
            String organisationName
    ) {}

    public record DashcamSummaryDto(UUID id, String name, String deviceId, String status) {}

    private static DashcamSummaryDto toDashcamSummary(DeviceEntity device) {
        return new DashcamSummaryDto(device.getId(), device.getName(), device.getSerialNo(), device.getStatus());
    }

    private static FuelReadingDto toFuelDto(FuelReading f) {
        return new FuelReadingDto(f.getId(), f.getDevice().getId(), f.getEventTime(), f.getReceivedAt(),
                f.getFuelLevelPct(), f.getFuelLiters(), f.getTemperatureC(), f.getTankId(),
                f.getRawLevel(), f.getSensorBatteryMv(), f.getSensorMac());
    }

    public record LiveGeofenceDto(
            UUID id,
            String name,
            String geofenceType,
            String severity,
            String geometryJson,
            Double centerLat,
            Double centerLng,
            Double radiusM,
            String location,
            String category,
            String tagsJson,
            boolean active,
            Instant createdAt,
            Instant updatedAt
    ) {}
}
