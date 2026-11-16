package com.trackpro.security;

import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.repository.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Delivery threads have no HTTP security context. Their actor comes from a verified, versioned socket session. */
@Service @Transactional(readOnly=true)
public class RealtimeFleetAccess {
    private final AccountScopeResolver scopes;private final DeviceRepository devices;private final TripRepository trips;private final DeviceLicenceGate licences;
    public RealtimeFleetAccess(AccountScopeResolver scopes,DeviceRepository devices,TripRepository trips,DeviceLicenceGate licences){this.scopes=scopes;this.devices=devices;this.trips=trips;this.licences=licences;}
    public boolean device(UUID actor,UUID id,String module){
        var scope=scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ);
        return accessible(scope,id)&&licences.permits(id,module);
    }
    public boolean deviceEvent(UUID actor,UUID id,String module,java.time.Instant capturedAt){
        var scope=scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ);
        var rows=devices.findScopedDirectoryRows(List.of(id),scope.global(),scope.personalAssignments(),scope.userId(),scope.accountIds().isEmpty()?Set.of(new UUID(0,0)):scope.accountIds());
        if(rows.isEmpty())return false;
        var boundary=rows.get(0).getDataVisibleFrom();
        if(boundary!=null&&(capturedAt==null||capturedAt.isBefore(boundary)))return false;
        return licences.permits(id,module);
    }
    public boolean organisation(UUID actor,UUID id){return scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ).permits(id);}
    public boolean driverScore(UUID actor,UUID organisation,UUID driver,UUID tripId){
        var scope=scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ);
        if(!scope.permits(organisation))return false;
        var trip=trips.findById(tripId).orElse(null);
        if(trip==null||trip.getDevice()==null||trip.getDriver()==null||!trip.getDriver().getId().equals(driver))return false;
        if(trip.getDriver().getOrganisation()==null||!trip.getDriver().getOrganisation().getId().equals(organisation)
                ||trip.getDevice().getOrganisation()==null||!trip.getDevice().getOrganisation().getId().equals(organisation))return false;
        return accessible(scope,trip.getDevice().getId())&&licences.permits(trip.getDevice().getId(),"video");
    }
    private boolean accessible(AccountScopeResolver.Scope scope,UUID id){
        return !devices.findScopedDirectoryRows(List.of(id),scope.global(),scope.personalAssignments(),scope.userId(),scope.accountIds().isEmpty()?Set.of(new UUID(0,0)):scope.accountIds()).isEmpty();
    }
}
