package com.trackpro.controller;

import com.trackpro.exception.NotFoundException;
import com.trackpro.exception.BadRequestException;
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
        // The whole period is scanned (light projection) so totals and the route cover it; the returned route keeps every
        // moving sample plus the ends of each stop, then is evenly thinned to the requested size.
        var loaded=telemetryRepository.findPlaybackSamples(deviceId, from, to, PageRequest.of(0,SCAN_LIMIT+1));
        boolean truncated=loaded.size()>SCAN_LIMIT;
        List<com.trackpro.repository.PlaybackSample> samples=loaded.stream().limit(SCAN_LIMIT).filter(PlaybackController::validFix).toList();
        double distanceM = 0;
        double maxSpeed = 0;
        double movingSpeedTotal = 0;
        int movingCount = 0;
        var route=new java.util.ArrayList<com.trackpro.repository.PlaybackSample>();
        for (int i = 0; i < samples.size(); i++) {
            var current = samples.get(i);
            var previous = i > 0 ? samples.get(i - 1) : null;
            double speed = speed(current);
            if (previous != null) {
                double segment = haversine(previous.latitude(), previous.longitude(), current.latitude(), current.longitude());
                // Parked GPS drift is not distance: count a segment when either end is moving or the vehicle relocated.
                double seconds=Duration.between(previous.eventTime(),current.eventTime()).toMillis()/1000d;
                if (seconds>0 && seconds<=300 && segment<=(250d/3.6)*seconds && (Math.max(speed, speed(previous)) > MOVING_KPH || segment >= RELOCATION_M)) distanceM += segment;
            }
            maxSpeed = Math.max(maxSpeed, speed);
            if (speed > MOVING_KPH) { movingSpeedTotal += speed; movingCount++; }
            var next = i + 1 < samples.size() ? samples.get(i + 1) : null;
            boolean moving = speed > MOVING_KPH;
            boolean stopEdge = previous == null || next == null || moving != (speed(previous) > MOVING_KPH) || (next != null && moving != (speed(next) > MOVING_KPH));
            boolean ignitionChange = previous != null && !java.util.Objects.equals(previous.ignition(), current.ignition());
            if (moving || stopEdge || ignitionChange) route.add(current);
        }
        List<PlaybackPointDto> points = thin(route, limit).stream().map(PlaybackController::toPoint).toList();
        long durationSeconds = samples.size() < 2 ? 0 : Math.max(0, Duration.between(samples.get(0).eventTime(), samples.get(samples.size() - 1).eventTime()).toSeconds());
        return new PlaybackDto(device.getId(), device.getName(), device.getImei(), from, to, points, distanceM, durationSeconds, movingCount == 0 ? 0 : movingSpeedTotal / movingCount, maxSpeed,truncated,route.size()>limit);
    }

    private static final int SCAN_LIMIT = 200_000;
    private static final double MOVING_KPH = 3;
    private static final double RELOCATION_M = 150;

    private static boolean validFix(com.trackpro.repository.PlaybackSample s) {
        return s.latitude()!=null&&s.longitude()!=null&&Double.isFinite(s.latitude())&&Double.isFinite(s.longitude())&&Math.abs(s.latitude())<=90&&Math.abs(s.longitude())<=180&&!(s.latitude()==0&&s.longitude()==0);
    }

    private static double speed(com.trackpro.repository.PlaybackSample s) {
        return s.speedKph()!=null&&Double.isFinite(s.speedKph())&&s.speedKph()>=0?s.speedKph():0;
    }

    /** Evenly spaced subset that always keeps the first and last sample. */
    static <T> List<T> thin(List<T> rows, int limit) {
        if (rows.size() <= limit) return rows;
        var out = new java.util.ArrayList<T>(limit);
        double step = (rows.size() - 1) / (double) (limit - 1);
        for (int i = 0; i < limit; i++) out.add(rows.get((int) Math.round(i * step)));
        return out;
    }

    private static PlaybackPointDto toPoint(com.trackpro.repository.PlaybackSample s) {
        return new PlaybackPointDto(s.id(), s.eventTime(), s.receivedAt(), s.latitude(), s.longitude(), s.speedKph(), s.headingDeg(), s.ignition(), s.voltageMv());
    }

    private static double haversine(double lat1d, double lng1d, double lat2d, double lng2d) {
        double earth = 6371000d;
        double lat1 = Math.toRadians(lat1d);
        double lat2 = Math.toRadians(lat2d);
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(lng2d - lng1d);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * earth * Math.asin(Math.sqrt(Math.max(0,Math.min(1,h))));
    }

    public record PlaybackPointDto(UUID id, Instant eventTime, Instant receivedAt, Double latitude, Double longitude, Double speedKph, Double headingDeg, Boolean ignition, Integer voltageMv) {}
    public record PlaybackDto(UUID deviceId, String deviceName, String imei, Instant from, Instant to, List<PlaybackPointDto> points, double distanceM, long durationSeconds, double averageSpeedKph, double maxSpeedKph,boolean truncated,boolean sampled) {}
}
