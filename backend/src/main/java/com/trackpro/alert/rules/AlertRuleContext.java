package com.trackpro.alert.rules;

import com.trackpro.alert.config.AlertThresholds;
import com.trackpro.alert.service.AlertRuleCache;
import com.trackpro.model.GeofenceEntity;
import com.trackpro.repository.GeofenceRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * Shared context passed to every alert rule. Wraps configuration lookup
 * and Redis access so rules don't repeat boilerplate.
 */
@Component
public class AlertRuleContext {

    private final AlertThresholds thresholds;
    @Nullable
    private final AlertRuleCache cache;
    private final GeofenceRepository geofenceRepository;
    private record Zones(java.time.Instant expires,List<GeofenceEntity> rows){}
    private final java.util.concurrent.ConcurrentHashMap<UUID,Zones> zones=new java.util.concurrent.ConcurrentHashMap<>();

    public AlertRuleContext(AlertThresholds thresholds,
                            @Nullable AlertRuleCache cache,
                            GeofenceRepository geofenceRepository) {
        this.thresholds = thresholds;
        this.cache = cache;
        this.geofenceRepository = geofenceRepository;
    }

    public AlertThresholds thresholds() {
        return thresholds;
    }

    @Nullable
    public AlertRuleCache cache() {
        return cache;
    }

    public List<GeofenceEntity> activeGeofencesForOrg(UUID organisationId) {
        if(organisationId==null)return List.of();
        var now=java.time.Instant.now();var saved=zones.get(organisationId);if(saved!=null&&saved.expires().isAfter(now))return saved.rows();
        if(zones.size()>=256){zones.entrySet().removeIf(entry->entry.getValue().expires().isBefore(now));if(zones.size()>=256)zones.entrySet().stream().min(java.util.Comparator.comparing(entry->entry.getValue().expires())).ifPresent(entry->zones.remove(entry.getKey()));}
        return zones.compute(organisationId,(id,previous)->{
            if(previous!=null&&previous.expires().isAfter(now))return previous;
            var rows=geofenceRepository.findByOrganisationIdAndActiveTrue(id,org.springframework.data.domain.PageRequest.of(0,1001));
            if(rows.size()>1000)throw new IllegalStateException("Active geofences exceed the synchronous rule limit");
            return new Zones(now.plusSeconds(5),List.copyOf(rows));
        }).rows();
    }
    @org.springframework.context.event.EventListener(com.trackpro.service.FleetRecordsChanged.class)
    public void invalidate(){zones.clear();places.clear();}

    @Nullable private com.trackpro.alert.service.AlertRuleConfig ruleConfig;
    @Nullable private com.trackpro.repository.PlaceRepository placeRepository;
    private record Places(java.time.Instant expires,List<com.trackpro.model.PlaceEntity> rows){}
    private final java.util.concurrent.ConcurrentHashMap<UUID,Places> places=new java.util.concurrent.ConcurrentHashMap<>();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setRuleConfig(com.trackpro.alert.service.AlertRuleConfig value){ruleConfig=value;}
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setPlaceRepository(com.trackpro.repository.PlaceRepository value){placeRepository=value;}

    /** Lowest threshold among the enabled account rules covering this device; empty means "use AlertThresholds". */
    public java.util.OptionalDouble threshold(com.trackpro.model.DeviceEntity device,com.trackpro.alert.AlertType type,String field){
        return ruleConfig==null?java.util.OptionalDouble.empty():ruleConfig.threshold(device,type,field);
    }

    public List<com.trackpro.model.PlaceEntity> activePlacesForOrg(UUID organisationId){
        if(organisationId==null||placeRepository==null)return List.of();
        var now=java.time.Instant.now();var saved=places.get(organisationId);if(saved!=null&&saved.expires().isAfter(now))return saved.rows();
        if(places.size()>=256){places.entrySet().removeIf(entry->entry.getValue().expires().isBefore(now));if(places.size()>=256)places.clear();}
        var rows=placeRepository.findByOrganisationIdAndActiveTrue(organisationId,org.springframework.data.domain.PageRequest.of(0,2001));
        if(rows.size()>2000)throw new IllegalStateException("Active places exceed the synchronous rule limit");
        var snapshot=new Places(now.plusSeconds(5),List.copyOf(rows));places.put(organisationId,snapshot);return snapshot.rows();
    }
}
