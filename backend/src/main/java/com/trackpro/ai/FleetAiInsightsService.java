package com.trackpro.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.ai.insight.FleetInsight;
import com.trackpro.ai.insight.FleetInsightEngine;
import com.trackpro.ai.insight.FleetInsightRepository;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FleetAiInsightsService {
    private static final String HEALTH_FORMULA =
            "Average of per-vehicle health: each vehicle starts at 100 and loses 40 per critical, 20 per high, 8 per medium and 2 per low open insight (floor 0); vehicles without open insights count as 100.";
    private final FleetToolRegistry tools;
    private final FleetInsightEngine engine;
    private final FleetInsightRepository repository;
    private final InsightVisibility visibility;
    private final ObjectMapper mapper;
    private final long cacheSeconds;
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.service.WorkspaceAccessService access;
    private Map<String,String> moduleAccess(UUID userId){if(access==null)return Map.of("control","WRITE","fuel","WRITE","maintenance","WRITE","video","WRITE","history","WRITE","reports","WRITE","settings","WRITE");return access.snapshot(userId).map(com.trackpro.service.WorkspaceAccessService.Snapshot::moduleAccess).orElse(Map.of());}
    private boolean allowedCategory(String category,boolean write,Map<String,String> rights){String module=switch(category==null?"":category.toUpperCase(Locale.ROOT)){case "FUEL"->"fuel";case "MAINTENANCE","COMPLIANCE"->"maintenance";case "DRIVERS","VIDEO"->"video";case "TRIPS","HISTORY"->"history";default->"control";};String permission=rights.getOrDefault(module,"NONE");return write?permission.equals("WRITE"):!permission.equals("NONE");}
    private final Map<String, CachedDashboard> cache = new ConcurrentHashMap<>();

    public FleetAiInsightsService(FleetToolRegistry tools, FleetInsightEngine engine,
            FleetInsightRepository repository, ObjectMapper mapper,
            @Value("${trackpro.ai.insights.cache-seconds:30}") long cacheSeconds,InsightVisibility visibility) {
        this.tools = tools;
        this.engine = engine;
        this.repository = repository;
        this.mapper = mapper;
        this.cacheSeconds = Math.max(1, cacheSeconds);this.visibility=visibility;
    }

    /** Compatibility view used by the conversational assistant. */
    public Insights current() {
        Dashboard dashboard = dashboard(null, null, null, null, 12);
        List<Recommendation> recommendations = dashboard.topInsights().stream()
                .map(item -> new Recommendation(item.severity(), item.category(), item.entityName(),
                        item.summary(), item.recommendedAction()))
                .toList();
        long critical = dashboard.summary().critical() + dashboard.summary().high();
        int offline = (int) dashboard.topInsights().stream()
                .filter(item -> "VEHICLE_OFFLINE".equals(item.type()) || "STALE_GPS".equals(item.type()))
                .count();
        return new Insights(dashboard.generatedAt(), dashboard.totalAssets(), offline, critical, recommendations);
    }

    @Transactional
    public Dashboard dashboard(String severity, String category, String status, UUID vehicleId, int requestedLimit) {
        FleetToolRegistry.FleetScope scope = tools.currentScope();
        int limit = Math.max(1, Math.min(requestedLimit, 100));
        var rights=moduleAccess(scope.userId());
        var selection=visibility.scope(scope.organisationIds());
        var all=visibility.visible(repository.canonical(selection.global(),selection.accounts().isEmpty()?java.util.Set.of(new UUID(0,0)):selection.accounts(),selection.personal(),selection.actor(),PageRequest.of(0,1000)),scope.organisationIds());
        expireOld(all);
        String visibleKey=com.trackpro.security.TokenHasher.sha256Hex(all.stream().map(item->item.getId()+":"+item.getStatus()+":"+item.getUpdatedAt()).sorted().toList().toString());
        String cacheKey = List.of(scope.identity(),visibleKey, String.valueOf(scope.orgId()),new java.util.TreeMap<>(rights), normal(severity), normal(category),
                normal(status), String.valueOf(vehicleId), limit).toString();
        CachedDashboard cached = cache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) return cached.value();
        List<InsightDto> filtered = all.stream()
                .filter(item->allowedCategory(item.getCategory(),false,rights))
                .filter(item -> matches(item.getSeverity(), severity))
                .filter(item -> matches(item.getCategory(), category))
                .filter(item -> status == null || status.isBlank()
                        ? "ACTIVE".equals(item.getStatus()) || "ACKNOWLEDGED".equals(item.getStatus())
                        : matches(item.getStatus(), status))
                .filter(item -> vehicleId == null || vehicleId.equals(item.getEntityId()))
                .sorted((left, right) -> {
                    int order = Integer.compare(priority(left.getSeverity()), priority(right.getSeverity()));
                    return order != 0 ? order : right.getLastObservedAt().compareTo(left.getLastObservedAt());
                })
                .map(this::toDto)
                .toList();
        SeveritySummary summary = summarize(filtered);
        Map<String, Long> categories = new LinkedHashMap<>();
        filtered.forEach(item -> categories.merge(item.category(), 1L, Long::sum));
        Dashboard value = new Dashboard(Instant.now(), scope.fleet().size(), healthScore(filtered, scope.fleet().size()), HEALTH_FORMULA,
                summary, categories, filtered.stream().limit(limit).toList());
        cache.entrySet().removeIf(entry->entry.getValue().expiresAt().isBefore(Instant.now()));
        if(cache.size()>=64)cache.entrySet().stream().min(java.util.Comparator.comparing(entry->entry.getValue().expiresAt())).ifPresent(entry->cache.remove(entry.getKey()));
        cache.put(cacheKey, new CachedDashboard(value, Instant.now().plusSeconds(cacheSeconds)));
        return value;
    }

    @Transactional(readOnly = true)
    public InsightDto detail(UUID id) {
        FleetToolRegistry.FleetScope scope = tools.currentScope();
        var rights=moduleAccess(scope.userId());
        return repository.findById(id).filter(item->ownedByCurrentScope(item,scope.organisationIds())).filter(item->!visibility.visible(List.of(item),scope.organisationIds()).isEmpty()).filter(item->allowedCategory(item.getCategory(),false,rights)).map(this::toDto)
                .orElseThrow(() -> new com.trackpro.exception.NotFoundException("Insight not found"));
    }

    @Transactional
    public InsightDto acknowledge(UUID id) {
        if(com.trackpro.security.CurrentUser.principal().roles().stream().noneMatch(java.util.Set.of("SUPER_ADMIN","ADMIN","TENANT_ADMIN","FLEET_MANAGER")::contains))throw new org.springframework.security.access.AccessDeniedException("A manager role is required to acknowledge insights");
        FleetToolRegistry.FleetScope scope = tools.currentScope();
        FleetInsight insight = repository.findById(id).filter(item->ownedByCurrentScope(item,scope.organisationIds())).filter(item->!visibility.visible(List.of(item),scope.organisationIds()).isEmpty())
                .orElseThrow(() -> new com.trackpro.exception.NotFoundException("Insight not found"));
        if(!allowedCategory(insight.getCategory(),true,moduleAccess(scope.userId())))throw new org.springframework.security.access.AccessDeniedException("Write access to this insight's module is required");
        if ("ACTIVE".equals(insight.getStatus())) {
            insight.setStatus("ACKNOWLEDGED");
            insight.setAcknowledgedAt(Instant.now());
            insight.setAcknowledgedBy(scope.userId());
            insight.setUpdatedAt(Instant.now());
            repository.save(insight);
            cache.clear();
        }
        return toDto(insight);
    }

    /**
     * The insight itself must belong to an account (or personal fleet) in the caller's current scope, matching the
     * dashboard's canonical query. A visible vehicle alone is not enough: after a transfer the previous account's
     * insights about that vehicle stay with the previous account.
     */
    private boolean ownedByCurrentScope(FleetInsight item,List<UUID> selected){
        var selection=visibility.scope(selected);
        if(selection.global())return true;
        if(item.getOrganisationId()!=null)return selection.accounts().contains(item.getOrganisationId());
        return selection.personal()&&selection.actor()!=null&&selection.actor().equals(item.getUserId());
    }

    public FleetInsightEngine.ScanHealth health() { return engine.health(); }

    /**
     * Fleet health as the average of per-vehicle health, so the score means the same for 10 or 10,000 vehicles:
     * a handful of issues on one vehicle lowers that vehicle, not the whole fleet to zero.
     */
    static int healthScore(List<InsightDto> open, int totalAssets) {
        Map<Object, Integer> penalties = new java.util.HashMap<>();
        for (InsightDto item : open) {
            int weight = switch (String.valueOf(item.severity()).toUpperCase(java.util.Locale.ROOT)) {
                case "CRITICAL" -> 40; case "HIGH" -> 20; case "MEDIUM" -> 8; case "LOW" -> 2; default -> 0;
            };
            Object key = item.entityId() != null ? item.entityId() : item.id();
            penalties.merge(key, weight, (a, b) -> Math.min(100, a + b));
        }
        int assets = Math.max(totalAssets, penalties.size());
        if (assets == 0) return 100;
        long lost = penalties.values().stream().mapToLong(Integer::longValue).sum();
        return (int) Math.round(Math.max(0, Math.min(100, 100.0 - lost / (double) assets)));
    }

    private void expireOld(List<FleetInsight> items) {
        Instant now = Instant.now();
        for (FleetInsight item : items) {
            if (item.getExpiresAt() != null && item.getExpiresAt().isBefore(now)
                    && ("ACTIVE".equals(item.getStatus()) || "ACKNOWLEDGED".equals(item.getStatus()))) {
                item.setStatus("EXPIRED");
                item.setUpdatedAt(now);
            }
        }
    }

    private SeveritySummary summarize(List<InsightDto> values) {
        Map<Severity, Long> counts = new EnumMap<>(Severity.class);
        for (Severity value : Severity.values()) counts.put(value, 0L);
        for (InsightDto value : values) {
            try { counts.merge(Severity.valueOf(value.severity()), 1L, Long::sum); }
            catch (IllegalArgumentException ignored) { counts.merge(Severity.INFO, 1L, Long::sum); }
        }
        return new SeveritySummary(counts.get(Severity.CRITICAL), counts.get(Severity.HIGH),
                counts.get(Severity.MEDIUM), counts.get(Severity.LOW), counts.get(Severity.INFO));
    }

    private InsightDto toDto(FleetInsight item) {
        Map<String, Object> metric = Map.of();
        try {
            if (item.getMetricJson() != null) metric = mapper.readValue(item.getMetricJson(), new TypeReference<>() {});
        } catch (Exception ignored) { metric = Map.of(); }
        return new InsightDto(item.getId(), item.getType(), item.getCategory(), item.getSeverity(), item.getTitle(),
                item.getSummary(), item.getReason(), item.getEntityType(), item.getEntityId(), item.getEntityName(),
                metric, item.getRecommendedAction(), item.getStatus(), item.getFirstObservedAt(),
                item.getLastObservedAt(), item.getAcknowledgedAt(), item.getResolvedAt());
    }

    private boolean matches(String actual, String expected) {
        return expected == null || expected.isBlank() || actual.equalsIgnoreCase(expected);
    }
    private String normal(String value) { return value == null ? "" : value.trim().toUpperCase(Locale.ROOT); }
    private int priority(String value) {
        return switch (normal(value)) { case "CRITICAL" -> 0; case "HIGH" -> 1; case "MEDIUM" -> 2; case "LOW" -> 3; default -> 4; };
    }

    private enum Severity { CRITICAL, HIGH, MEDIUM, LOW, INFO }
    private record CachedDashboard(Dashboard value, Instant expiresAt) {}
    public record Recommendation(String priority, String category, String vehicle, String reason, String suggestion) {}
    public record Insights(Instant generatedAt, int totalAssets, int offlineDevices, long criticalIssues,
                           List<Recommendation> recommendedActions) {}
    public record SeveritySummary(long critical, long high, long medium, long low, long info) {}
    public record Dashboard(Instant generatedAt, int totalAssets, int fleetHealthScore, String healthFormula,
                            SeveritySummary summary, Map<String, Long> categories, List<InsightDto> topInsights) {}
    public record InsightDto(UUID id, String type, String category, String severity, String title, String summary,
            String reason, String entityType, UUID entityId, String entityName, Map<String, Object> metric,
            String recommendedAction, String status, Instant firstObservedAt, Instant lastObservedAt,
            Instant acknowledgedAt, Instant resolvedAt) {}
}
