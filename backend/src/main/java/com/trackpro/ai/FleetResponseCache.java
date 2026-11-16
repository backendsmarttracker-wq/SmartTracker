package com.trackpro.ai;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FleetResponseCache {
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Duration ttl;

    public FleetResponseCache(@Value("${trackpro.ai.cache-ttl-seconds:30}") int ttlSeconds) {
        ttl = Duration.ofSeconds(Math.max(1, ttlSeconds));
    }

    public Optional<String> get(String key) {
        Entry entry = entries.get(key);
        if (entry == null) return Optional.empty();
        if (entry.createdAt().plus(ttl).isBefore(Instant.now())) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.response());
    }

    public void put(String key, String response) {
        if (entries.size() > 1000) entries.entrySet().removeIf(item -> item.getValue().createdAt().plus(ttl).isBefore(Instant.now()));
        entries.put(key, new Entry(response, Instant.now()));
    }

    record Entry(String response, Instant createdAt) {}
}
