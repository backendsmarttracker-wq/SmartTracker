package com.trackpro.alert.rules;

import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.model.DeviceEntity;
import com.trackpro.telemetry.DeviceFrame;
import java.util.List;

public interface AlertRule {
    com.trackpro.alert.AlertType getType();
    List<AlertEvent> evaluate(DeviceFrame current, DeviceFrame previous, DeviceEntity device, AlertRuleContext context);

    /**
     * Alarm-only evaluation of a late (historical) record. Rules that raise device-alarm alerts override this; the
     * default raises nothing, so position-derived rules never fire on late records.
     */
    default List<AlertEvent> evaluateLateAlarms(DeviceFrame current, DeviceEntity device, AlertRuleContext context) {
        return List.of();
    }
}
