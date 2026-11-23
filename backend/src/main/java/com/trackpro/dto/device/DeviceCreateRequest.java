package com.trackpro.dto.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record DeviceCreateRequest(
        @NotBlank
        @Pattern(regexp = "^[0-9]{10,20}$")
        String imei,
        @NotBlank
        @Size(max = 120)
        String name,
        String deviceType,
        String firmware,
        String simCard,
        String serialNo,
        String vehiclePlate,
        String notes,
        @Pattern(regexp = "^(gt06|teltonika|jt808|jt1078|mettax)$") String protocol,
        @Size(max = 128) String model,
        java.util.UUID organisationId,
        @Size(max=40) String mobileCarrier,
        @Pattern(regexp="[0-9]{8,24}") String simIccid,
        @Size(max=120) String simApn,
        @Size(max=40) String objectIcon,
        @jakarta.validation.constraints.DecimalMin("0") @jakarta.validation.constraints.DecimalMax("10000000") @jakarta.validation.constraints.Digits(integer=8,fraction=3) java.math.BigDecimal odometerKm,
        @jakarta.validation.Valid DeviceRegistrationDetails registrationDetails,
        java.util.UUID licencePackId
) {
    public DeviceCreateRequest(String imei, String name, String deviceType, String firmware, String simCard, String serialNo, String vehiclePlate, String notes) {
        this(imei, name, deviceType, firmware, simCard, serialNo, vehiclePlate, notes, null, null,null,null,null,null,null,null,null,null);
    }
}
