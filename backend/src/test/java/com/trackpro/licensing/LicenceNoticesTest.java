package com.trackpro.licensing;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class LicenceNoticesTest {
    private static final Instant NOW = Instant.parse("2026-11-28T08:00:00Z");
    private static String tier(Duration untilExpiry) { return LicenceNotices.tier(NOW.plus(untilExpiry), NOW); }

    @Test void warningsFollowThe30_14_7_1DayScheduleThenGrace() {
        assertNull(tier(Duration.ofDays(31)));
        assertEquals("30d", tier(Duration.ofDays(30)));
        assertEquals("30d", tier(Duration.ofDays(15)));
        assertEquals("14d", tier(Duration.ofDays(14)));
        assertEquals("7d", tier(Duration.ofDays(7)));
        assertEquals("7d", tier(Duration.ofDays(2)));
        assertEquals("1d", tier(Duration.ofHours(24)));
        assertEquals("1d", tier(Duration.ofMinutes(1)));
        assertEquals("grace", tier(Duration.ZERO));
        assertEquals("grace", tier(Duration.ofDays(-3)));
    }

    @Test void tiersEscalateInOrderSoEachIsSentOnce() {
        assertEquals(java.util.List.of("30d", "14d", "7d", "1d", "grace"), LicenceNotices.TIERS);
    }
}
