package com.trackpro.dto.alert;

import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.UUID;

public record AlertNotificationSettingRequest(
        @NotBlank @jakarta.validation.constraints.Size(max=160) String alertTitle,
        @jakarta.validation.constraints.Size(max=160) String subUserName,
        @jakarta.validation.constraints.Size(max=160) String vehicleGroupName,
        @jakarta.validation.constraints.Size(max=200) List<@jakarta.validation.constraints.NotNull UUID> vehicleIds,
        boolean webNotifications,
        boolean sound,
        boolean mobileAppNotifications,
        boolean emailNotifications,
        boolean tripsOnly
) {
}
