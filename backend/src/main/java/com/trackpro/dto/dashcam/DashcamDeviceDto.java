package com.trackpro.dto.dashcam;

import java.time.Instant;
import java.util.UUID;

public record DashcamDeviceDto(
        UUID id,
        String imei,
        String name,
        String vehiclePlate,
        String manufacturer,
        String model,
        String cameraId,
        UUID assignedVehicleId,
        String assignedVehicleName,
        String status,
        boolean provisioned,
        boolean online,
        Instant lastSeenAt,
        DashcamEventDto latestEvent
) {}
