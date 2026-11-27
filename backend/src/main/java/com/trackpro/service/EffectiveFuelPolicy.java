package com.trackpro.service;

import com.trackpro.alert.AlertType;
import com.trackpro.alert.service.AlertRuleConfig;
import com.trackpro.model.DeviceEntity;
import org.springframework.stereotype.Service;

/** Shared account thresholds with explicit sensor/vehicle policy overrides. */
@Service
public class EffectiveFuelPolicy {
    private final OperationalAlertPolicyService operations;
    private final AlertRuleConfig rules;
    public EffectiveFuelPolicy(OperationalAlertPolicyService operations,AlertRuleConfig rules){this.operations=operations;this.rules=rules;}
    public OperationalAlertPolicyService.FuelPolicy forSensor(DeviceEntity sensor){
        double low=rules.threshold(sensor,AlertType.LOW_FUEL,"percent").orElse(15);
        double drain=rules.threshold(sensor,AlertType.FUEL_DRAINAGE,"percent").orElse(10);
        var defaults=new OperationalAlertPolicyService.FuelPolicy(true,low,true,drain,5);
        var tracker=sensor.getGatewayDevice();
        if(tracker!=null&&tracker.getOrganisation()!=null&&sensor.getOrganisation()!=null&&tracker.getOrganisation().getId().equals(sensor.getOrganisation().getId()))defaults=operations.fuel(tracker,defaults);
        return operations.fuel(sensor,defaults);
    }
}
