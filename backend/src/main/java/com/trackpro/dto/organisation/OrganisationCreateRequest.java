package com.trackpro.dto.organisation;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record OrganisationCreateRequest(
        @NotBlank @Size(max = 200)
        String name,

        @NotBlank(message = "Enter an account name or slug") @Pattern(regexp = "^[a-z0-9-]{2,120}$", message = "Slug needs at least two letters or digits")
        String slug,

        @NotBlank @Email
        String adminEmail,

        String plan,

        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(1000000) int vehicleLimit,
        java.util.UUID parentId,
        @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(365) Integer trialDays
) {
    /** Accepts any typed slug (or none) and stores its canonical form: lowercase letters, digits and single hyphens. */
    public OrganisationCreateRequest {
        slug = canonicalSlug(slug == null || slug.isBlank() ? name : slug);
        if (adminEmail != null) adminEmail = adminEmail.trim();
        if (name != null) name = name.trim();
    }

    static String canonicalSlug(String value) {
        if (value == null) return null;
        String slug = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return slug.length() > 120 ? slug.substring(0, 120).replaceAll("-+$", "") : slug;
    }

    public OrganisationCreateRequest(String name,String slug,String adminEmail,String plan,int vehicleLimit,java.util.UUID parentId){this(name,slug,adminEmail,plan,vehicleLimit,parentId,null);}
}
