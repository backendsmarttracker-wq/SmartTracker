package com.trackpro.telemetry;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Alarm a tracker reported for one record, decoded from its protocol (GT06 alarm byte, Teltonika event IO,
 * explicit JSON alarm tokens). A frame carries them as a comma-separated list of names; most carry one.
 */
public enum DeviceAlarm {
    SOS,
    POWER_CUT,
    POWER_RESTORED,
    SHOCK,
    TAMPER,
    TOWING,
    JAMMING,
    LOW_BATTERY,
    DOOR,
    CRASH,
    ANTENNA_CUT,
    POWER_OFF,
    GEOFENCE_ENTER,
    GEOFENCE_EXIT,
    OVERSPEED;

    /** Alarms that describe a discrete incident and still deserve one alert when the record arrives late. */
    private static final Set<DeviceAlarm> INCIDENTS = EnumSet.of(SOS, POWER_CUT, TAMPER, TOWING, CRASH, DOOR, JAMMING, ANTENNA_CUT);

    public boolean incident() { return INCIDENTS.contains(this); }

    /** Parses a stored list; unknown or blank entries are ignored. */
    public static Set<DeviceAlarm> parse(String value) {
        EnumSet<DeviceAlarm> alarms = EnumSet.noneOf(DeviceAlarm.class);
        if (value == null || value.isBlank()) return alarms;
        for (String part : value.split(",")) {
            String name = part.trim().toUpperCase(Locale.ROOT);
            if (name.isEmpty()) continue;
            try { alarms.add(DeviceAlarm.valueOf(name)); } catch (IllegalArgumentException ignored) { }
        }
        return alarms;
    }

    /** Joins alarms in declaration order; null when there are none. */
    public static String join(Collection<DeviceAlarm> alarms) {
        if (alarms == null || alarms.stream().noneMatch(java.util.Objects::nonNull)) return null;
        return EnumSet.copyOf(alarms.stream().filter(java.util.Objects::nonNull).toList()).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    /** Joins the given alarms, ignoring nulls (a decoder passes null for "no alarm"). */
    public static String of(DeviceAlarm... alarms) {
        if (alarms == null) return null;
        return join(java.util.Arrays.stream(alarms).filter(java.util.Objects::nonNull).toList());
    }

    /** True when the list names at least one incident alarm. */
    public static boolean hasIncident(String value) {
        return parse(value).stream().anyMatch(DeviceAlarm::incident);
    }
}
