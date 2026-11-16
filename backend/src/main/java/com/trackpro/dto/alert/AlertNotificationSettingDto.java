package com.trackpro.dto.alert;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AlertNotificationSettingDto(
        UUID id,
        String alertKey,
        String alertTitle,
        String subUserName,
        String vehicleGroupName,
        List<UUID> vehicleIds,
        boolean webNotifications,
        boolean sound,
        boolean mobileAppNotifications,
        boolean emailNotifications,
        boolean tripsOnly,
        Instant createdAt,
        Instant updatedAt
) {
}
