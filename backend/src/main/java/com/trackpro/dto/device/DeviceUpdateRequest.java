package com.trackpro.dto.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Vehicle/device edit by an account user with device-management rights. A field left out (null) is unchanged; an
 * empty string clears an optional field. Device type and IMEI stay platform-admin changes (they affect routing and
 * licence capacity).
 */
public record DeviceUpdateRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 40) String vehiclePlate,
        @Size(max = 30) @Pattern(regexp = "^[0-9+ ()-]*$", message = "SIM number may contain digits, spaces, + ( ) and -") String simNumber,
        @Size(max = 40) String mobileCarrier,
        @Size(max = 40) String objectIcon,
        @Size(max = 1000) String notes,
        @jakarta.validation.constraints.DecimalMin("0") @jakarta.validation.constraints.DecimalMax("10000000") @jakarta.validation.constraints.Digits(integer=8,fraction=3) java.math.BigDecimal odometerKm,
        @jakarta.validation.Valid DeviceRegistrationDetails registrationDetails,
        @Pattern(regexp="^(gt06|teltonika|jt808|jt1078|mettax)$") String protocol
) {
    public DeviceUpdateRequest(String name, String vehiclePlate, String simNumber, String mobileCarrier, String objectIcon, String notes) { this(name, vehiclePlate, simNumber, mobileCarrier, objectIcon, notes, null,null,null); }
    public DeviceUpdateRequest(String name) { this(name, null, null, null, null, null); }
}
