package com.trackpro.sms;

import com.trackpro.model.DeviceEntity;
import jakarta.persistence.PostUpdate;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Retires a pending activation-reply correlation (Redis phone to IMEI) after commit when a device's SIM changes,
 * whichever service applied the change. Instantiated by Hibernate through Spring's bean container.
 */
public class DeviceSimChangeListener {
    @Autowired(required = false)
    private ObjectProvider<DeviceActivationService> activation;

    @PostUpdate
    void afterUpdate(DeviceEntity device) {
        String previous = device.getPersistedSimNumber();
        if (previous != null && !previous.isBlank() && !Objects.equals(previous, device.getSimNumber())) {
            DeviceActivationService service = activation == null ? null : activation.getIfAvailable();
            if (service != null) service.forgetPending(previous);
        }
        device.markSimNumberPersisted();
    }
}
