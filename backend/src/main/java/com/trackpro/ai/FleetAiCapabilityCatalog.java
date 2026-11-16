package com.trackpro.ai;

import com.trackpro.exception.UnauthorizedException;
import com.trackpro.security.CurrentUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class FleetAiCapabilityCatalog {
    private static final Set<String> ALL_ROLES = Set.of("SUPER_ADMIN", "ADMIN", "TENANT_ADMIN", "FLEET_MANAGER", "DRIVER", "VIEWER");
    private static final Set<String> MANAGERS = Set.of("SUPER_ADMIN", "ADMIN", "TENANT_ADMIN", "FLEET_MANAGER");
    private static final Set<String> ADMINS = Set.of("SUPER_ADMIN", "ADMIN", "TENANT_ADMIN");
    private final Map<String, ToolMetadata> tools = new LinkedHashMap<>();
    @org.springframework.beans.factory.annotation.Autowired
    private com.trackpro.service.WorkspaceAccessService access;

    public FleetAiCapabilityCatalog() {
        register(Domain.FLEET_MONITORING, ALL_ROLES, "get_fleet_status", "get_vehicle_status", "get_vehicle_location",
                "get_moving_vehicles", "get_idle_vehicles", "get_stopped_vehicles", "get_offline_vehicles",
                "get_online_vehicles", "get_vehicle_last_seen", "get_vehicle_speed", "get_vehicle_ignition_state");
        register(Domain.DRIVER_INTELLIGENCE, MANAGERS, "get_driver_score", "get_driver_behavior", "get_speeding_events",
                "get_harsh_braking_events", "get_harsh_acceleration_events", "get_driver_risk_summary");
        register(Domain.FUEL_INTELLIGENCE, MANAGERS, "get_fuel_level", "get_fuel_consumption", "get_fuel_refills",
                "get_fuel_drops", "get_fuel_anomalies");
        register(Domain.TRIP_INTELLIGENCE, ALL_ROLES, "get_trip_history", "get_recent_trips", "get_trip_summary",
                "get_trip_distance", "get_trip_duration");
        register(Domain.MAINTENANCE_INTELLIGENCE, MANAGERS, "get_maintenance_status", "get_service_history",
                "get_upcoming_service", "get_overdue_service", "get_vehicle_odometer", "rank_maintenance_risks");
        register(Domain.ALERT_INTELLIGENCE, ALL_ROLES, "get_active_alerts", "get_recent_alerts", "get_alert_history",
                "get_alerts_by_vehicle", "prioritize_alerts", "summarize_alerts");
        register(Domain.COMPLIANCE, MANAGERS, "get_vehicle_documents", "get_expiring_documents", "get_expired_documents",
                "get_insurance_status", "get_inspection_status");
        register(Domain.DEVICE_DIAGNOSTICS, MANAGERS, "get_device_status", "get_tracker_last_seen", "get_device_signal_status",
                "get_gps_status", "get_gsm_status", "get_device_battery", "diagnose_offline_device");
        register(Domain.INCIDENT_INVESTIGATION, MANAGERS, "get_incident_timeline", "get_vehicle_events_between",
                "get_speed_history", "get_location_history", "get_alerts_between");
        register(Domain.REPORTING_ANALYTICS, MANAGERS, "generate_daily_fleet_brief", "generate_weekly_fleet_brief",
                "generate_monthly_fleet_brief", "compare_fleet_periods");
        register(Domain.OPERATIONS_COPILOT, MANAGERS, "get_operations_priorities", "get_fleet_risks");
        register(Domain.ADMIN_DIAGNOSTICS, ADMINS, "get_ingestion_status", "get_data_pipeline_status",
                "get_tracker_connection_summary", "get_ai_service_status");
    }

    private void register(Domain domain, Set<String> permissions, String... names) {
        for (String name : names) tools.put(name, new ToolMetadata(name, domain.name().toLowerCase(), "read", false,
                permissions.stream().sorted().toList(), 3000));
    }

    public ToolMetadata metadata(String name) { return tools.get(name); }
    public List<ToolMetadata> all() { return List.copyOf(tools.values()); }

    public void requireAccess(String name) {
        ToolMetadata metadata = tools.get(name);
        if (metadata == null) return;
        boolean allowed = CurrentUser.principal().roles().stream().anyMatch(metadata.permissions()::contains);
        if (!allowed) throw new UnauthorizedException("You do not have permission to use this Fleet AI capability");
        if(access!=null){String module=switch(metadata.domain()){case "fuel_intelligence"->"fuel";case "trip_intelligence","incident_investigation"->"history";case "maintenance_intelligence","compliance"->"maintenance";case "driver_intelligence"->"video";case "reporting_analytics"->"reports";default->"control";};var current=access.snapshot(CurrentUser.userId()).orElseThrow(()->new UnauthorizedException("Authentication required"));if("NONE".equals(current.moduleAccess().getOrDefault(module,"NONE")))throw new org.springframework.security.access.AccessDeniedException("This Fleet AI capability is not enabled for your account or role");}
    }

    public enum Domain {
        FLEET_MONITORING, DRIVER_INTELLIGENCE, FUEL_INTELLIGENCE, TRIP_INTELLIGENCE,
        MAINTENANCE_INTELLIGENCE, ALERT_INTELLIGENCE, ASSET_UTILIZATION, COMPLIANCE,
        DEVICE_DIAGNOSTICS, INCIDENT_INVESTIGATION, REPORTING_ANALYTICS, OPERATIONS_COPILOT,
        CUSTOMER_SUPPORT, ADMIN_DIAGNOSTICS
    }

    public record ToolMetadata(String name, String domain, String access, boolean confirmationRequired,
                               List<String> permissions, int timeoutMs) {}
}
