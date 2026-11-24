package com.trackpro.alert.rules;

import com.trackpro.alert.AlertType;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.model.DeviceEntity;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Per-tracker state shared by the device-alarm rules: latched conditions (power cut, low battery), alarm episodes
 * and per-type cooldowns. Uses the transactional rule state when available; otherwise (unit tests, no store) an
 * in-memory map owned by the rule instance.
 */
final class DeviceAlarmState {

    private static final int LOCAL_LIMIT = 10_000;
    private final ConcurrentMap<String, String> local = new ConcurrentHashMap<>();

    record Latch(String value, Instant at) {}

    Optional<Latch> latch(DeviceEntity device, String name, AlertRuleContext context) {
        return read(device, name, context).map(raw -> {
            int split = raw.lastIndexOf('@');
            if (split < 0) return new Latch(raw, Instant.EPOCH);
            try { return new Latch(raw.substring(0, split), Instant.parse(raw.substring(split + 1))); }
            catch (RuntimeException malformed) { return new Latch(raw.substring(0, split), Instant.EPOCH); }
        });
    }

    void setLatch(DeviceEntity device, String name, String value, Instant at, AlertRuleContext context) {
        write(device, name, value + "@" + at, context);
    }

    /**
     * Records one occurrence of a held alarm. True when it starts a new episode, i.e. the same alarm was not seen
     * within {@code gap} of this record (devices repeat held alarms on every report while they last).
     */
    boolean newEpisode(DeviceEntity device, String name, Instant at, Duration gap, AlertRuleContext context) {
        Instant last = read(device, "episode:" + name, context).map(DeviceAlarmState::instant).orElse(null);
        Instant newest = last == null || at.isAfter(last) ? at : last;
        write(device, "episode:" + name, newest.toString(), context);
        return last == null || Duration.between(last, at).abs().compareTo(gap) > 0;
    }

    /** True (and records the firing) when no alert of this type fired for the tracker within {@code cooldown}. */
    boolean cooldownElapsed(DeviceEntity device, AlertType type, Instant at, Duration cooldown, AlertRuleContext context) {
        AlertRuleCache cache = context == null ? null : context.cache();
        Optional<Instant> last = cache != null ? cache.getLastAlertTime(device.getId(), type)
                : Optional.ofNullable(local.get(device.getId() + ":fired:" + type)).map(DeviceAlarmState::instant);
        if (last.isPresent() && last.get() != null && Duration.between(last.get(), at).abs().compareTo(cooldown) < 0) return false;
        if (cache != null) cache.setLastAlertTime(device.getId(), type, at);
        else putLocal(device.getId() + ":fired:" + type, at.toString());
        return true;
    }

    private Optional<String> read(DeviceEntity device, String name, AlertRuleContext context) {
        AlertRuleCache cache = context == null ? null : context.cache();
        if (cache != null) return cache.getDeviceState(device.getId(), name);
        return Optional.ofNullable(local.get(device.getId() + ":" + name));
    }

    private void write(DeviceEntity device, String name, String value, AlertRuleContext context) {
        AlertRuleCache cache = context == null ? null : context.cache();
        if (cache != null) cache.setDeviceState(device.getId(), name, value);
        else putLocal(device.getId() + ":" + name, value);
    }

    private void putLocal(String key, String value) {
        if (local.size() >= LOCAL_LIMIT && !local.containsKey(key)) local.clear();
        local.put(key, value);
    }

    private static Instant instant(String value) {
        try { return Instant.parse(value); } catch (RuntimeException malformed) { return null; }
    }
}
