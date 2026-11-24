package com.trackpro.alert.rules;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.GeofenceEntity;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Checks every active geofence for the vehicle's org. Fires ENTER when transitioning
 * from outside→inside, EXIT when inside→outside. Uses JTS for polygons and Haversine for circles.
 */
@Component
public class GeofenceRule implements AlertRule {

    private static final Logger log = LoggerFactory.getLogger(GeofenceRule.class);
    private static final GeometryFactory GEO_FACTORY = new GeometryFactory();
    private static final double EARTH_RADIUS_M = 6_371_000;

    private final ObjectMapper objectMapper;

    public GeofenceRule(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public AlertType getType() {
        return AlertType.GEOFENCE_ENTER;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        List<AlertEvent> events = new ArrayList<>();
        // No-fix, zero or out-of-range positions never move a vehicle across a boundary.
        if (!ZoneMath.validFix(current)) return events;
        if (device.getOrganisation() == null || context.cache() == null) return events;

        UUID orgId = device.getOrganisation().getId();
        UUID deviceId = device.getId();
        Instant now = current.eventTime() != null ? current.eventTime() : Instant.now();

        for (GeofenceEntity geofence : context.activeGeofencesForOrg(orgId)) {
            Optional<Boolean> previouslyInside = context.cache().getGeofenceInside(geofence.getId(), deviceId);
            boolean wasInside = previouslyInside.orElse(false);
            boolean currentlyInside = isInside(current.latitude(), current.longitude(), geofence, wasInside);

            if (previouslyInside.isPresent()) {
                if (!wasInside && currentlyInside) {
                    events.add(buildEvent(current, device, geofence, AlertType.GEOFENCE_ENTER, now));
                } else if (wasInside && !currentlyInside) {
                    events.add(buildEvent(current, device, geofence, AlertType.GEOFENCE_EXIT, now));
                }
            }
            context.cache().setGeofenceInside(geofence.getId(), deviceId, currentlyInside);
        }
        return events;
    }

    /** Entry is exact; exit waits until the vehicle is 25 m beyond the boundary (circles and polygons). */
    private boolean isInside(double lat, double lon, GeofenceEntity geofence, boolean wasInside) {
        if (geofence.getGeofenceType() == GeofenceEntity.GeofenceType.CIRCLE) {
            return geofence.getRadiusM() != null && geofence.getRadiusM() >= 20
                    && geofence.getCenterLat() != null && geofence.getCenterLng() != null
                    && ZoneMath.insideCircle(lat, lon, geofence.getCenterLat(), geofence.getCenterLng(), geofence.getRadiusM(), wasInside);
        }
        try {
            Polygon polygon = com.trackpro.geofence.GeofenceGeometry.polygon(objectMapper, geofence.getGeometryJson());
            if (polygon.covers(GEO_FACTORY.createPoint(new Coordinate(lon, lat)))) return true;
            return wasInside && ZoneMath.distanceOutsideM(polygon, lat, lon) <= ZoneMath.EXIT_HYSTERESIS_M;
        } catch (IllegalArgumentException e) {
            log.warn("Invalid geofence geometry: {}", e.getMessage());
            return false;
        }
    }

    private AlertEvent buildEvent(DeviceFrame current, DeviceEntity device, GeofenceEntity geofence,
                                   AlertType type, Instant now) {
        AlertSeverity severity = geofence.getSeverity() == GeofenceEntity.GeofenceSeverity.HIGH
                ? AlertSeverity.HIGH
                : geofence.getSeverity() == GeofenceEntity.GeofenceSeverity.MEDIUM
                ? AlertSeverity.MEDIUM
                : AlertSeverity.LOW;
        return AlertEvent.builder()
                .deviceId(device.getId())
                .imei(device.getImei())
                .orgId(device.getOrganisation().getId())
                .alertType(type)
                .severity(severity)
                .message(String.format("%s geofence '%s'", type == AlertType.GEOFENCE_ENTER ? "Entered" : "Exited", geofence.getName()))
                .alertTime(now)
                .latitude(current.latitude())
                .longitude(current.longitude())
                .relatedGeofenceId(geofence.getId())
                .relatedGeofenceName(geofence.getName())
                .build();
    }
}
