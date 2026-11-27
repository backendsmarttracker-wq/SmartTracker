package com.trackpro.alert.service;

import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.dto.AlertRuleConditions;
import com.trackpro.model.AlertRuleEntity;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.AlertRuleRepository;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Read side of account alert rules: a short-lived in-memory snapshot of each account's ENABLED rules,
 * invalidated on every rule write. Used centrally by {@link AlertService#fire} (gating) and by the rule
 * evaluators / offline scheduler to read thresholds.
 */
@Component
public class AlertRuleConfig {
    /** Schedules are evaluated in the account time zone; accounts carry no zone yet, so the platform default applies. */
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Africa/Lagos");
    private static final Duration TTL = Duration.ofSeconds(30);
    private static final int MAX_ACCOUNTS = 2048;

    /** Immutable view of an enabled rule; never a managed entity. */
    public record Rule(UUID id, UUID organisationId, String name, AlertType type, AlertRuleConditions conditions,
                       Set<UUID> vehicleIds, Set<UUID> geofenceIds, Set<UUID> placeIds, boolean notifyWeb,
                       boolean notifyEmail, List<String> emails, int cooldownMinutes) {
        public boolean appliesTo(UUID deviceId) { return vehicleIds.isEmpty() || vehicleIds.contains(deviceId); }
    }

    private record Snapshot(Instant expires, List<Rule> rules) {}

    private final AlertRuleRepository repository;
    private final Map<UUID, Snapshot> snapshots = new ConcurrentHashMap<>();

    public AlertRuleConfig(AlertRuleRepository repository) { this.repository = repository; }

    public List<Rule> enabledRules(UUID organisationId) {
        if (organisationId == null) return List.of();
        Instant now = Instant.now();
        var saved = snapshots.get(organisationId);
        if (saved != null && saved.expires().isAfter(now)) return saved.rules();
        if (snapshots.size() >= MAX_ACCOUNTS) snapshots.entrySet().removeIf(entry -> !entry.getValue().expires().isAfter(now));
        if (snapshots.size() >= MAX_ACCOUNTS) snapshots.clear();
        var rules = repository.findByOrganisationIdAndEnabledTrue(organisationId).stream()
                .sorted(Comparator.comparing(AlertRuleEntity::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(AlertRuleEntity::getName))
                .map(AlertRuleConfig::view).filter(Objects::nonNull).toList();
        snapshots.put(organisationId, new Snapshot(now.plus(TTL), rules));
        return rules;
    }

    public void invalidate(UUID organisationId) { if (organisationId != null) snapshots.remove(organisationId); }
    public void invalidateAll() { snapshots.clear(); }

    private static UUID organisation(DeviceEntity device) {
        return device == null || device.getOrganisation() == null ? null : device.getOrganisation().getId();
    }

    /** Enabled rules of this type that cover the device (vehicle filter only; zones and schedule not applied). */
    public List<Rule> applicable(DeviceEntity device, AlertType type) {
        UUID org = organisation(device);
        if (org == null) return List.of();
        // A camera or sensor attached to a vehicle is covered by rules that name the vehicle.
        UUID gateway = device.getGatewayDevice() == null ? null : device.getGatewayDevice().getId();
        return enabledRules(org).stream().filter(rule -> rule.type() == type
                && (rule.appliesTo(device.getId()) || gateway != null && rule.vehicleIds().contains(gateway))).toList();
    }

    /** True when an alert of this type could be generated for the device. Devices without an account are always allowed. */
    public boolean enabled(DeviceEntity device, AlertType type) {
        return organisation(device) == null || !applicable(device, type).isEmpty();
    }

    /**
     * Lowest threshold set by the enabled rules covering this device ("speedKph", "minutes", "voltage", "percent").
     * Empty when no applicable rule sets the field; callers fall back to {@code AlertThresholds}.
     */
    public OptionalDouble threshold(DeviceEntity device, AlertType type, String field) {
        var values=applicable(device, type).stream().map(rule -> rule.conditions().number(field)).filter(Objects::nonNull).mapToDouble(Double::doubleValue);
        return type==AlertType.LOW_FUEL?values.max():values.min();
    }

    /** The rules that allow this alert: type, vehicle, zone/place, schedule and threshold all match. */
    public List<Rule> matching(DeviceEntity device, AlertEvent event) {
        var out = new ArrayList<Rule>();
        Instant at = event.alertTime() == null ? Instant.now() : event.alertTime();
        for (Rule rule : applicable(device, event.alertType())) {
            if (!zoneMatches(rule, event) || !scheduled(rule.conditions().schedule(), at) || !thresholdMet(rule, device, event)) continue;
            out.add(rule);
        }
        return out;
    }

    private static boolean zoneMatches(Rule rule, AlertEvent event) {
        return switch (event.alertType()) {
            case GEOFENCE_ENTER, GEOFENCE_EXIT -> rule.geofenceIds().isEmpty() || event.relatedGeofenceId() != null && rule.geofenceIds().contains(event.relatedGeofenceId());
            case POI_ENTER, POI_EXIT -> rule.placeIds().isEmpty() || event.relatedPlaceId() != null && rule.placeIds().contains(event.relatedPlaceId());
            default -> true;
        };
    }

    private static boolean thresholdMet(Rule rule, DeviceEntity device, AlertEvent event) {
        var c = rule.conditions();
        return switch (event.alertType()) {
            // A per-vehicle speed limit overrides account rule thresholds.
            case OVERSPEED -> c.speedKph() == null || event.speedKph() == null || device.getSpeedLimitKmh() != null || event.speedKph() > c.speedKph();
            case IDLE_EXCEEDED, DEVICE_OFFLINE -> c.minutes() == null || event.durationSeconds() == null || event.durationSeconds() >= c.minutes() * 60L;
            case GPS_SIGNAL_LOSS -> c.minutes() == null || event.durationSeconds() != null && event.durationSeconds() >= c.minutes() * 60L;
            case LOW_FUEL -> c.percent() == null || event.fuelPercent() != null && event.fuelPercent() < c.percent();
            case FUEL_DRAINAGE -> c.percent() == null || event.fuelPercent() != null && event.fuelPercent() >= c.percent();
            default -> true;
        };
    }

    public static boolean scheduled(AlertRuleConditions.Schedule schedule, Instant at) {
        if (schedule == null || schedule.days() == null || schedule.days().isEmpty()) return true;
        var local = at.atZone(DEFAULT_ZONE);
        LocalTime start = LocalTime.parse(schedule.start()), end = LocalTime.parse(schedule.end()), time = local.toLocalTime();
        int today = local.getDayOfWeek().getValue(), yesterday = local.getDayOfWeek().minus(1).getValue();
        if (start.equals(end)) return schedule.days().contains(today);
        if (start.isBefore(end)) return schedule.days().contains(today) && !time.isBefore(start) && time.isBefore(end);
        // Overnight window belongs to the day it starts on.
        return schedule.days().contains(today) && !time.isBefore(start) || schedule.days().contains(yesterday) && time.isBefore(end);
    }

    static Rule view(AlertRuleEntity entity) {
        AlertType type;
        try { type = AlertType.valueOf(entity.getType()); } catch (IllegalArgumentException unknown) { return null; }
        var c = entity.getConditions();
        return new Rule(entity.getId(), entity.getOrganisationId(), entity.getName(), type, c, ids(entity.getVehicleIds()),
                ids(c.geofenceIds()), ids(c.placeIds()), entity.isNotifyWeb(), entity.isNotifyEmail(),
                List.copyOf(entity.getEmails()), entity.getCooldownMinutes());
    }

    private static Set<UUID> ids(List<String> values) {
        if (values == null || values.isEmpty()) return Set.of();
        var out = new LinkedHashSet<UUID>();
        for (String value : values) { try { out.add(UUID.fromString(value)); } catch (IllegalArgumentException ignored) {} }
        return Set.copyOf(out);
    }
}
