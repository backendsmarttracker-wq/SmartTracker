package com.trackpro.dto.admin;

import java.time.Instant;
import java.util.UUID;

public record AdminMapObjectDto(
        UUID id,
        String name,
        String imei,
        String vehiclePlate,
        String deviceType,
        String objectIcon,
        String deviceStatus,
        String liveStatus,
        UUID organisationId,
        String organisationName,
        UUID ownerId,
        String ownerName,
        Double latitude,
        Double longitude,
        Double speedKph,
        Double headingDeg,
        Boolean ignition,
        Integer voltageMv,
        Integer satellites,
        Instant positionTime,
        Instant lastReportedAt
) {}
