package com.trackpro.repository;

import java.time.Instant;
import java.util.UUID;

/** One replay position: the columns history playback needs, read without loading telemetry entities. */
public record PlaybackSample(UUID id, Instant eventTime, Instant receivedAt, Double latitude, Double longitude, Double speedKph,
        Double headingDeg, Boolean ignition, Integer voltageMv) {}
