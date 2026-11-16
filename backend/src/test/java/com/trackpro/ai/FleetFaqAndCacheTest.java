package com.trackpro.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class FleetFaqAndCacheTest {
    @Test
    void matchesExactAndSimilarFaqs() {
        FleetFaqService service = new FleetFaqService(new ObjectMapper());
        service.load();
        assertThat(service.match("What is geofencing?")).isPresent();
        assertThat(service.match("Could you explain geofence please?")).isPresent();
        assertThat(service.match("Where is Truck 12?")).isEmpty();
    }

    @Test
    void expiresCachedResponses() throws Exception {
        FleetResponseCache cache = new FleetResponseCache(1);
        cache.put("tenant:user:fleet", "answer");
        assertThat(cache.get("tenant:user:fleet")).contains("answer");
        Thread.sleep(1100);
        assertThat(cache.get("tenant:user:fleet")).isEmpty();
    }
}
