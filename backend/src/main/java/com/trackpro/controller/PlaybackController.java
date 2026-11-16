package com.trackpro.controller;

import com.trackpro.exception.NotFoundException;
import com.trackpro.exception.BadRequestException;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.CurrentUser;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/playback")
public class PlaybackController {
    private final TelemetryEventRepository telemetryRepository;
    private final com.trackpro.service.DeviceDirectoryService directory;
    private final com.trackpro.licensing.DeviceLicenceGate licences;

    public PlaybackController(com.trackpro.service.DeviceDirectoryService directory, TelemetryEventRepository telemetryRepository,com.trackpro.licensing.DeviceLicenceGate licences) {
        this.directory=directory;this.licences=licences;
        this.telemetryRepository = telemetryRepository;
    }

    @GetMapping
    public PlaybackDto playback(
            @RequestParam UUID deviceId,
            @RequestParam Instant from,
            @RequestParam Instant to,
            @RequestParam(defaultValue = "5000") int limit,
            @RequestParam(required=false) List<UUID> organisationId
    ) {
        if (!from.isBefore(to)) throw new BadRequestException("Playback start must be before end");
        if (Duration.between(from, to).compareTo(Duration.ofDays(31)) > 0) throw new BadRequestException("Playback range cannot exceed 31 days");
        if(limit<2||limit>10000)throw new BadRequestException("Playback limit must be between 2 and 10000");
        directory.validateSelection(organisationId);
        var device=directory.require(deviceId,com.trackpro.security.PlatformCapability.DEVICE_READ);
        if(organisationId!=null&&(organisationId.size()>1000||device.getOrganisation()==null||!organisationId.contains(device.getOrganisation().getId())))throw new NotFoundException("Device is outside the selected accounts");
        licences.require(deviceId,"history");
        var loaded=telemetryRepository.findPlayback(deviceId, from, to, PageRequest.of(0,limit+1));
        boolean truncated=loaded.size()>limit;
        List<TelemetryEvent> events=loaded.stream().limit(limit).filter(event->event.getLatitude()!=null&&event.getLongitude()!=null&&Double.isFinite(event.getLatitude())&&Double.isFinite(event.getLongitude())&&Math.abs(event.getLatitude())<=90&&Math.abs(event.getLongitude())<=180).toList();
        List<PlaybackPointDto> points = events.stream().map(PlaybackController::toPoint).toList();
        double distanceM = 0;
        double maxSpeed = 0;
        double speedTotal = 0;
        int speedCount = 0;
        for (int i = 0; i < events.size(); i++) {
            TelemetryEvent current = events.get(i);
            if (i > 0) distanceM += haversine(events.get(i - 1), current);
            if (current.getSpeedKph() != null&&Double.isFinite(current.getSpeedKph())&&current.getSpeedKph()>=0) {
                maxSpeed = Math.max(maxSpeed, current.getSpeedKph());
                speedTotal += current.getSpeedKph();
                speedCount++;
            }
        }
        long durationSeconds = events.size() < 2 ? 0 : Math.max(0, Duration.between(events.get(0).getEventTime(), events.get(events.size() - 1).getEventTime()).toSeconds());
        return new PlaybackDto(device.getId(), device.getName(), device.getImei(), from, to, points, distanceM, durationSeconds, speedCount == 0 ? 0 : speedTotal / speedCount, maxSpeed,truncated);
    }

    private static PlaybackPointDto toPoint(TelemetryEvent event) {
        return new PlaybackPointDto(event.getId(), event.getEventTime(), event.getReceivedAt(), event.getLatitude(), event.getLongitude(), event.getSpeedKph(), event.getHeadingDeg(), event.getIgnition(), event.getVoltageMv());
    }

    private static double haversine(TelemetryEvent a, TelemetryEvent b) {
        double earth = 6371000d;
        double lat1 = Math.toRadians(a.getLatitude());
        double lat2 = Math.toRadians(b.getLatitude());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(b.getLongitude() - a.getLongitude());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * earth * Math.asin(Math.sqrt(Math.max(0,Math.min(1,h))));
    }

    public record PlaybackPointDto(UUID id, Instant eventTime, Instant receivedAt, Double latitude, Double longitude, Double speedKph, Double headingDeg, Boolean ignition, Integer voltageMv) {}
    public record PlaybackDto(UUID deviceId, String deviceName, String imei, Instant from, Instant to, List<PlaybackPointDto> points, double distanceM, long durationSeconds, double averageSpeedKph, double maxSpeedKph,boolean truncated) {}
}
