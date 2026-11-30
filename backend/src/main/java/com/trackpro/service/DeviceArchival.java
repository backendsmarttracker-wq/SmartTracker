package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import com.trackpro.licensing.LicenceGateway;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.security.CurrentUser;
import java.time.Instant;
import org.springframework.data.domain.PageRequest;

/**
 * Device removal archives instead of deleting. Deleting would cascade through telemetry, alerts, fuel,
 * trips and scores. An archived device keeps those rows, releases its licence seat, leaves every live
 * scope (directory, map, counts, capacity and IMEI resolution) and frees its IMEI for re-registration.
 * Restoring is deliberately not offered: re-registering the IMEI creates a new live device whose
 * history starts afresh; the archived row stays for authorised historical/reporting access.
 */
final class DeviceArchival {
    private DeviceArchival(){}
    /** Caller must already hold the device's write scope and run inside a transaction. */
    static void archive(DeviceRepository devices,LicenceGateway licences,DeviceEntity device){
        if(device.getArchivedAt()!=null)return;
        if(!devices.findByGatewayDeviceId(device.getId(),PageRequest.of(0,1)).isEmpty())
            throw new BadRequestException("Archive or detach this vehicle's accessories first");
        licences.release(device.getId());
        device.setStatus("Archived");
        device.getLinkedAccounts().clear(); // An archived vehicle is no longer shared with secondary accounts.
        device.archive(CurrentUser.userId(),Instant.now());
        devices.saveAndFlush(device);
    }
}
