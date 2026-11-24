package com.trackpro.alert.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Normalised alert-rule conditions. Only the fields a rule type uses are kept; absent fields mean
 * "use the type default" (thresholds) or "all" (zone/place filters). A null schedule means always.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AlertRuleConditions(
        Double speedKph,
        Integer minutes,
        Double voltage,
        Double percent,
        List<String> geofenceIds,
        List<String> placeIds,
        Schedule schedule
) {
    public static final AlertRuleConditions EMPTY = new AlertRuleConditions(null, null, null, null, null, null, null);

    /** days: 1=Mon..7=Sun; start/end "HH:mm". end before start spans midnight; start == end covers the whole day. */
    public record Schedule(List<Integer> days, String start, String end) {}

    public Double number(String field) {
        return switch (field) {
            case "speedKph" -> speedKph;
            case "minutes" -> minutes == null ? null : minutes.doubleValue();
            case "voltage" -> voltage;
            case "percent" -> percent;
            default -> null;
        };
    }
}
