package com.trackpro.dto.organisation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrganisationSlugTest {
    @Test
    void typedSlugIsStoredInCanonicalForm() {
        var request = new OrganisationCreateRequest("MARGARET-SMARTPRO", "MARGARET-SMARTPRO", " a@b.test ", "Basic", 10, null);
        assertThat(request.slug()).isEqualTo("margaret-smartpro");
        assertThat(request.adminEmail()).isEqualTo("a@b.test");
    }

    @Test
    void missingSlugIsDerivedFromTheName() {
        assertThat(new OrganisationCreateRequest("Café  Fleet & Co.", "", "a@b.test", null, 1, null).slug()).isEqualTo("cafe-fleet-co");
        assertThat(new OrganisationCreateRequest("Lagos Logistics", null, "a@b.test", null, 1, null).slug()).isEqualTo("lagos-logistics");
    }
}
