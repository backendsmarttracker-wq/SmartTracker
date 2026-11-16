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
    public void invalidate(){zones.clear();}
}
