package com.trackpro.history;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import java.time.Instant;
import java.util.UUID;

/** An alert raised during a replayed period (overspeed, harsh driving, geofence entry/exit, alarms). */
public record RouteEvent(UUID id, Instant time, AlertType type, AlertSeverity severity, String message, Double latitude,
        Double longitude, Double speedKph, String geofenceName) {}
