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
    /**
     * The actor's current right to receive events for one device and module, as a value that can be reused for a
     * short time. The ownership boundary is kept rather than pre-applied, so every event is still checked against
     * its own capture time.
     */
    public record DeviceGrant(boolean visible,java.time.Instant visibleFrom,boolean licensed){
        public static final DeviceGrant DENIED=new DeviceGrant(false,null,false);
        public boolean permits(java.time.Instant capturedAt){
            if(!visible||!licensed)return false;
            return visibleFrom==null||capturedAt!=null&&!capturedAt.isBefore(visibleFrom);
        }
    }
    public DeviceGrant deviceGrant(UUID actor,UUID id,String module){
        var scope=scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ);
        var rows=devices.findScopedDirectoryRows(List.of(id),scope.global(),scope.personalAssignments(),scope.userId(),scope.accountIds().isEmpty()?Set.of(new UUID(0,0)):scope.accountIds());
        if(rows.isEmpty())return DeviceGrant.DENIED;
        return new DeviceGrant(true,rows.get(0).getDataVisibleFrom(),licences.permits(id,module));
    }
    public boolean deviceEvent(UUID actor,UUID id,String module,java.time.Instant capturedAt){
        return deviceGrant(actor,id,module).permits(capturedAt);
    }
    public boolean organisation(UUID actor,UUID id){return scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ).permits(id);}
    /** Whole-platform readers (root) are the only actors that may subscribe to the fleet-wide realtime topics. */
    public boolean global(UUID actor){return scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ).global();}
    /** Maximum personally assigned devices whose per-device topics are offered to an account-less user. */
    static final int PERSONAL_TOPIC_LIMIT=500;
    /** Realtime destinations a viewer may subscribe to, grouped by stream. Every entry passes the SUBSCRIBE check. */
    public record Topics(List<String> telemetry,List<String> alerts,List<String> locations){}
    public Topics topics(UUID actor){
        var scope=scopes.forVerifiedActor(actor,PlatformCapability.DEVICE_READ);
        if(scope.global())return new Topics(List.of("/topic/telemetry"),List.of("/topic/alerts"),List.of("/topic/locations"));
        var telemetry=new ArrayList<String>();var alerts=new ArrayList<String>();var locations=new ArrayList<String>();
        for(UUID account:new TreeSet<>(scope.accountIds())){
            telemetry.add("/topic/accounts/"+account+"/telemetry");alerts.add("/topic/accounts/"+account+"/alerts");locations.add("/topic/accounts/"+account+"/locations");
        }
        if(scope.personalAssignments()){
            var assigned=devices.findByOwnerId(actor,org.springframework.data.domain.PageRequest.of(0,PERSONAL_TOPIC_LIMIT)).stream().map(com.trackpro.model.DeviceEntity::getId).distinct().toList();
            if(!assigned.isEmpty()){
                var visible=devices.findScopedDirectoryRows(assigned,false,true,actor,Set.of(new UUID(0,0))).stream().map(com.trackpro.model.DeviceEntity::getId).collect(java.util.stream.Collectors.toSet());
                var licensed=licences.permitted(visible,"control");
                for(UUID id:assigned)if(visible.contains(id)&&licensed.contains(id)){
                    telemetry.add("/topic/devices/"+id+"/telemetry");alerts.add("/topic/devices/"+id+"/alerts");locations.add("/topic/devices/"+id+"/location");
                }
            }
        }
        return new Topics(List.copyOf(telemetry),List.copyOf(alerts),List.copyOf(locations));
    }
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
