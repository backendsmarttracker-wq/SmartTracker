package com.trackpro.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.config.ResendProperties;
import org.junit.jupiter.api.Test;

class CrmEmailTemplateTest {
    @Test
    void rendersBrandedAndEscapedHtml() {
        ResendProperties properties = new ResendProperties(true, "key", "https://api.resend.com",
                "Smart Tracker", "support@smarttracker.cloud", "support@smarttracker.cloud", "secret",
                "https://smarttracker.cloud/logo.png", "https://smarttracker.cloud");

        String html = new CrmEmailTemplate(properties).render("Hello <Customer>\nYour fleet is ready.");

        assertThat(html).contains("https://smarttracker.cloud/logo.png");
        assertThat(html).contains("Hello &lt;Customer&gt;<br>Your fleet is ready.");
        assertThat(html).doesNotContain("Hello <Customer>");
    }
}
