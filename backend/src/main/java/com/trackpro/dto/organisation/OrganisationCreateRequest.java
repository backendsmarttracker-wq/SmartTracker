package com.trackpro.dto.organisation;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record OrganisationCreateRequest(
        @NotBlank @Size(max = 200)
        String name,

        @NotBlank @Pattern(regexp = "^[a-z0-9-]{2,120}$", message = "Slug must be lowercase letters, digits or hyphens")
        String slug,

        @NotBlank @Email
        String adminEmail,

        String plan,

        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(1000000) int vehicleLimit,
        java.util.UUID parentId,
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(365) Integer trialDays
) {
    public OrganisationCreateRequest(String name,String slug,String adminEmail,String plan,int vehicleLimit,java.util.UUID parentId){this(name,slug,adminEmail,plan,vehicleLimit,parentId,null);}
}
