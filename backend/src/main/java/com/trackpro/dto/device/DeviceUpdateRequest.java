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
        @Size(max = 1000) String notes
) {
    public DeviceUpdateRequest(String name) { this(name, null, null, null, null, null); }
}
