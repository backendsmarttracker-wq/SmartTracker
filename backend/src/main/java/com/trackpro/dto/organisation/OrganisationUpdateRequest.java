package com.trackpro.dto.organisation;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

public record OrganisationUpdateRequest(
        @Size(max = 200) String name,
        String plan,
        String status,
        @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(1000000) int vehicleLimit,
        @Email @Size(max = 320) String adminEmail
) {
    public OrganisationUpdateRequest {
        if (adminEmail != null) adminEmail = adminEmail.trim();
    }

    public OrganisationUpdateRequest(String name, String plan, String status, int vehicleLimit) {
        this(name, plan, status, vehicleLimit, null);
    }
}
