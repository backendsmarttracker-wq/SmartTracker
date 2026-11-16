package com.trackpro.dto.organisation;

import jakarta.validation.constraints.Size;

public record OrganisationUpdateRequest(
        @Size(max = 200) String name,
        String plan,
        String status,
        @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(1000000) int vehicleLimit
) {}
