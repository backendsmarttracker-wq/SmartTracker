package com.trackpro.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Secondary accounts linked to a device, cached briefly for the realtime fan-out on every position.
 * Link changes evict the entry; the 30 s expiry bounds staleness across instances.
 */
@Component
public class DeviceAccountLinks {
    private static final long TTL_MILLIS = 30_000;
    private record Entry(List<UUID> accounts, long loadedAt) {}
    private final JdbcTemplate jdbc;
    private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();

    public DeviceAccountLinks(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<UUID> accounts(UUID deviceId) {
        if (deviceId == null) return List.of();
        long now = System.currentTimeMillis();
        Entry entry = cache.get(deviceId);
        if (entry == null || now - entry.loadedAt() > TTL_MILLIS) {
            entry = new Entry(List.copyOf(jdbc.queryForList(
                    "SELECT organisation_id FROM device_account_links WHERE device_id=?", UUID.class, deviceId)), now);
            if (cache.size() > 50_000) cache.clear();
            cache.put(deviceId, entry);
        }
        return entry.accounts();
    }

    public void evict(UUID deviceId) { cache.remove(deviceId); }
}
