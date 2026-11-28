package com.trackpro.repository;

import java.time.Instant;
import java.util.UUID;

/** One replay position: the columns history playback needs, read without loading telemetry entities. */
public record PlaybackSample(UUID id, Instant eventTime, Instant receivedAt, Double latitude, Double longitude, Double speedKph,
        Double headingDeg, Boolean ignition, Integer voltageMv, Long odometerM) {
    /** A position without an odometer reading. */
    public PlaybackSample(UUID id, Instant eventTime, Instant receivedAt, Double latitude, Double longitude, Double speedKph,
            Double headingDeg, Boolean ignition, Integer voltageMv) {
        this(id, eventTime, receivedAt, latitude, longitude, speedKph, headingDeg, ignition, voltageMv, null);
    }
}
