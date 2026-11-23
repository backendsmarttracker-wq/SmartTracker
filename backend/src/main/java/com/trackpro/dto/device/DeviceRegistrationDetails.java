package com.trackpro.dto.device;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

public record DeviceRegistrationDetails(
    @Size(max=80) String vehicleMake,
    @Size(max=80) String vehicleModel,
    @Size(max=120) String vehicleOwner,
    @Size(max=120) String driverName,
    @Size(max=40) String driverContact,
    LocalDate insuranceExpiry,
    LocalDate installDate,
    @Min(10) @Max(86400) Integer reportingIntervalSeconds
) {}
