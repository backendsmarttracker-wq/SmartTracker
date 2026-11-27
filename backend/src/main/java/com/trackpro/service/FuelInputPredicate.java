package com.trackpro.service;

/** Explicit tank sensors, or the tracker's own reported tank when no accessory tank replaces it. Alias d is scoped first. */
public final class FuelInputPredicate {
    private FuelInputPredicate(){}
    public static final String SQL=" AND (lower(coalesce(d.device_type,''))='fuel sensor' OR (d.gateway_device_id IS NULL AND EXISTS(SELECT 1 FROM fuel_readings own_fuel WHERE own_fuel.device_id=d.id) AND NOT EXISTS(SELECT 1 FROM devices tank WHERE tank.gateway_device_id=d.id AND tank.archived_at IS NULL AND tank.organisation_id=d.organisation_id AND lower(tank.device_type)='fuel sensor')))";
}
