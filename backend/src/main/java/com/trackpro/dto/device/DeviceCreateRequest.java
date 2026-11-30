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
        @Pattern(regexp = "^[a-z][a-z0-9]{1,23}$") String protocol,
        @Size(max = 128) String model,
        java.util.UUID organisationId,
        @Size(max=40) String mobileCarrier,
        @Pattern(regexp="[0-9]{8,24}") String simIccid,
        @Size(max=120) String simApn,
        @Size(max=40) String objectIcon,
        @jakarta.validation.constraints.DecimalMin("0") @jakarta.validation.constraints.DecimalMax("10000000") @jakarta.validation.constraints.Digits(integer=8,fraction=3) java.math.BigDecimal odometerKm,
        @jakarta.validation.Valid DeviceRegistrationDetails registrationDetails,
        java.util.UUID licencePackId,
        /* Account that should also see the vehicle when it is registered in another account (no free seat there). */
        java.util.UUID secondaryAccountId
) {
    public DeviceCreateRequest(String imei,String name,String deviceType,String firmware,String simCard,String serialNo,String vehiclePlate,String notes,
            String protocol,String model,java.util.UUID organisationId,String mobileCarrier,String simIccid,String simApn,String objectIcon,
            java.math.BigDecimal odometerKm,DeviceRegistrationDetails registrationDetails,java.util.UUID licencePackId){
        this(imei,name,deviceType,firmware,simCard,serialNo,vehiclePlate,notes,protocol,model,organisationId,mobileCarrier,simIccid,simApn,objectIcon,odometerKm,registrationDetails,licencePackId,null);
    }
    public DeviceCreateRequest(String imei, String name, String deviceType, String firmware, String simCard, String serialNo, String vehiclePlate, String notes) {
        this(imei, name, deviceType, firmware, simCard, serialNo, vehiclePlate, notes, null, null,null,null,null,null,null,null,null,null,null);
    }
}
