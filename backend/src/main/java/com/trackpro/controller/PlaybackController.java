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

    public PlaybackController(com.trackpro.service.DeviceDirectoryService directory, TelemetryEventRepository telemetryRepository,com.trackpro.licensing.DeviceLicenceGate licences,com.trackpro.repository.DeviceAlertRepository alerts) {
        this.directory=directory;this.licences=licences;this.alerts=alerts;
        this.telemetryRepository = telemetryRepository;
        this.reader=new com.trackpro.history.PlaybackReader(directory,telemetryRepository,licences);
    }
    private final com.trackpro.history.PlaybackReader reader;
    private final com.trackpro.repository.DeviceAlertRepository alerts;

    /** Alerts raised during the period (overspeed, harsh driving, geofence, alarms) for markers on the replayed route. */
    @GetMapping("/events")
    public List<com.trackpro.history.RouteEvent> events(@RequestParam UUID deviceId,@RequestParam Instant from,@RequestParam Instant to,
            @RequestParam(required=false) List<UUID> organisationId){
        com.trackpro.history.PlaybackReader.checkRange(from,to);
        reader.authorise(deviceId,organisationId);
        return alerts.findRouteEvents(deviceId,from,to,PageRequest.of(0,2000));
    }

    /** Full-resolution download of the period: points or trips CSV, GPX, KML (Google Earth) or a PDF trip report. */
    @GetMapping("/export")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> export(@RequestParam UUID deviceId,@RequestParam Instant from,@RequestParam Instant to,
            @RequestParam(defaultValue="csv") String format,@RequestParam(defaultValue="UTC") String timezone,
            @RequestParam(required=false) List<UUID> organisationId) throws java.io.IOException {
        com.trackpro.history.PlaybackReader.checkRange(from,to);
        java.time.ZoneId zone;try{zone=java.time.ZoneId.of(timezone);}catch(java.time.DateTimeException invalid){throw new BadRequestException("Unknown timezone");}
        String kind=format.toLowerCase(java.util.Locale.ROOT);
        if(!java.util.Set.of("csv","trips-csv","gpx","kml","pdf").contains(kind))throw new BadRequestException("Export format must be csv, trips-csv, gpx, kml or pdf");
        var loaded=reader.load(deviceId,from,to,organisationId);
        var device=loaded.device();
        String vehicle=device.getVehiclePlate()!=null&&!device.getVehiclePlate().isBlank()?device.getVehiclePlate():device.getName();
        var context=new com.trackpro.history.RouteExport.Context(vehicle,from,to,zone,loaded.samples(),com.trackpro.history.RouteAnalysis.analyse(loaded.samples()),java.util.Map.of(),loaded.truncated());
        var buffer=new java.io.ByteArrayOutputStream();
        String type,ext;
        switch(kind){
            case "pdf"->{com.trackpro.history.TripReportPdf.write(context,buffer);type="application/pdf";ext="pdf";}
            default->{
                try(var writer=new java.io.OutputStreamWriter(buffer,java.nio.charset.StandardCharsets.UTF_8)){
                    switch(kind){
                        case "gpx"->com.trackpro.history.RouteExport.gpx(context,writer);
                        case "kml"->com.trackpro.history.RouteExport.kml(context,writer);
                        case "trips-csv"->com.trackpro.history.RouteExport.tripsCsv(context,writer);
                        default->com.trackpro.history.RouteExport.pointsCsv(context,writer);
                    }
                }
                type=switch(kind){case "gpx"->"application/gpx+xml";case "kml"->"application/vnd.google-earth.kml+xml";default->"text/csv";};
                ext=switch(kind){case "gpx"->"gpx";case "kml"->"kml";default->"csv";};
            }
        }
        String safe=vehicle==null?"vehicle":vehicle.replaceAll("[^A-Za-z0-9_-]+","-");
        String name=safe+"_"+java.time.LocalDate.ofInstant(from,zone)+(kind.equals("trips-csv")?"_trips":kind.equals("pdf")?"_trip-report":"_route")+"."+ext;
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,org.springframework.http.ContentDisposition.attachment().filename(name).build().toString())
                .header(org.springframework.http.HttpHeaders.CACHE_CONTROL,"private, no-store")
                .contentType(org.springframework.http.MediaType.parseMediaType(type))
                .body(new org.springframework.core.io.ByteArrayResource(buffer.toByteArray()));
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
        // Access, account selection and licence are checked before any position is read.
        var loadedRoute=reader.load(deviceId,from,to,organisationId);
        var device=loadedRoute.device();
        // The whole period is scanned (light projection) so totals and the route cover it; the returned route keeps every
        // moving sample plus the ends of each stop, then is evenly thinned to the requested size.
        boolean truncated=loadedRoute.truncated();
        List<com.trackpro.repository.PlaybackSample> samples=loadedRoute.samples();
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
        var analysis=com.trackpro.history.RouteAnalysis.analyse(samples);
        var trips=analysis.trips().stream().map(PlaybackController::toTrip).toList();
        var stops=analysis.stops().stream().map(stop->new StopDto(stop.kind().name(),stop.start(),stop.end(),stop.latitude(),stop.longitude(),stop.durationSeconds(),stop.withinTrip())).toList();
        var summary=analysis.summary();
        return new PlaybackDto(device.getId(), device.getName(), device.getImei(), from, to, points, distanceM, durationSeconds, movingCount == 0 ? 0 : movingSpeedTotal / movingCount, maxSpeed,truncated,route.size()>limit,
                device.getVehiclePlate(),samples.size(),trips,stops,summary.movingSeconds(),summary.idleSeconds(),summary.stoppedSeconds());
    }

    private static final double MOVING_KPH = 3;
    private static final double RELOCATION_M = 150;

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
        return new PlaybackPointDto(s.id(), s.eventTime(), s.receivedAt(), s.latitude(), s.longitude(), s.speedKph(), s.headingDeg(), s.ignition(), s.voltageMv(), s.odometerM());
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

    static TripDto toTrip(com.trackpro.history.RouteAnalysis.Trip t){
        return new TripDto(t.number(),t.start(),t.end(),t.startLatitude(),t.startLongitude(),t.endLatitude(),t.endLongitude(),t.distanceM(),t.durationSeconds(),t.movingSeconds(),t.idleSeconds(),t.stoppedSeconds(),t.maxSpeedKph(),t.averageSpeedKph(),t.startOdometerM(),t.endOdometerM());
    }

    public record PlaybackPointDto(UUID id, Instant eventTime, Instant receivedAt, Double latitude, Double longitude, Double speedKph, Double headingDeg, Boolean ignition, Integer voltageMv, Long odometerM) {}
    public record TripDto(int number, Instant startTime, Instant endTime, double startLatitude, double startLongitude, double endLatitude, double endLongitude, double distanceM, long durationSeconds, long movingSeconds, long idleSeconds, long stoppedSeconds, double maxSpeedKph, double averageSpeedKph, Long startOdometerM, Long endOdometerM) {}
    /** kind: STOP (parked), IDLE (engine on, stationary) or GAP (no reports while the vehicle moved elsewhere). */
    public record StopDto(String kind, Instant startTime, Instant endTime, double latitude, double longitude, long durationSeconds, boolean withinTrip) {}
    public record PlaybackDto(UUID deviceId, String deviceName, String imei, Instant from, Instant to, List<PlaybackPointDto> points, double distanceM, long durationSeconds, double averageSpeedKph, double maxSpeedKph,boolean truncated,boolean sampled,
            String vehiclePlate, int sampleCount, List<TripDto> trips, List<StopDto> stops, long movingSeconds, long idleSeconds, long stoppedSeconds) {}
}
