package com.trackpro.alert.rules;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.PlaceEntity;
import com.trackpro.telemetry.DeviceFrame;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Arrival at / departure from the account's places (points of interest). A place is a circle of its radius
 * (100 m when none is set); departure waits for a 25 m margin beyond the radius. State is durable per
 * (vehicle, place) so restarts do not replay or lose transitions.
 */
@Component
public class PoiRule implements AlertRule {
    static final double DEFAULT_RADIUS_M = 100;

    @Override
    public AlertType getType() {
        return AlertType.POI_ENTER;
    }

    @Override
    public List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context) {
        List<AlertEvent> events = new ArrayList<>();
        if (!ZoneMath.validFix(current) || device.getOrganisation() == null || context.cache() == null) return events;
        UUID deviceId = device.getId();
        Instant now = current.eventTime() != null ? current.eventTime() : Instant.now();
        for (PlaceEntity place : context.activePlacesForOrg(device.getOrganisation().getId())) {
            double radius = place.getRadiusM() > 0 ? place.getRadiusM() : DEFAULT_RADIUS_M;
            Optional<Boolean> previouslyInside = context.cache().getPlaceInside(place.getId(), deviceId);
            boolean wasInside = previouslyInside.orElse(false);
            boolean inside = ZoneMath.insideCircle(current.latitude(), current.longitude(), place.getLatitude(), place.getLongitude(), radius, wasInside);
            if (previouslyInside.isPresent() && wasInside != inside) {
                events.add(event(current, device, place, inside ? AlertType.POI_ENTER : AlertType.POI_EXIT, now));
            }
            // Write only on change: an unchanged far-away place costs no state write per position.
            if (previouslyInside.isEmpty() || wasInside != inside) context.cache().setPlaceInside(place.getId(), deviceId, inside);
        }
        return events;
    }

    private AlertEvent event(DeviceFrame current, DeviceEntity device, PlaceEntity place, AlertType type, Instant now) {
        return AlertEvent.builder()
                .deviceId(device.getId())
                .imei(device.getImei())
                .orgId(device.getOrganisation().getId())
                .alertType(type)
                .severity(AlertSeverity.LOW)
                .message(String.format("%s place '%s'", type == AlertType.POI_ENTER ? "Arrived at" : "Left", place.getName()))
                .alertTime(now)
                .latitude(current.latitude())
                .longitude(current.longitude())
                .speedKph(current.speedKph())
                .relatedPlaceId(place.getId())
                .relatedPlaceName(place.getName())
                .build();
    }
}
