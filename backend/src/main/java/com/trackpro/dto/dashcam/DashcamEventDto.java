package com.trackpro.dto.dashcam;

import java.time.Instant;
import java.util.UUID;

public record DashcamEventDto(
        UUID id,
        Instant eventTime,
        String eventType,
        String severity,
        Double latitude,
        Double longitude,
        Double speedKph,
        String clipUrl,
        String thumbnailUrl,
        String metadata
) {}
