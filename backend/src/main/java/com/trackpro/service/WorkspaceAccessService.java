package com.trackpro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.FleetRecordRepository;
import com.trackpro.repository.UserRepository;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceAccessService {
    public static final List<String> MODULES=List.of("control","history","fuel","video","maintenance","reports","settings");
    public record Snapshot(UUID userId,String email,List<String> roles,long tokenVersion,Map<String,String> moduleAccess) {
        public boolean permits(String path,String method){
            if(roles.contains("SUPER_ADMIN"))return true;
            // Issuing a connection credential grants no write access to fleet data.
            if(path.equals("/api/v1/realtime/ticket")&&method.equals("POST"))return permits("/api/v1/live-tracking/objects","GET");
            if(path.equals("/api/v1/users/me")&&List.of("GET","PUT").contains(method)||path.startsWith("/api/v1/auth/")||path.equals("/api/v1/platform/support-contacts")||path.startsWith("/api/v1/fleet-records/support-ticket"))return true;
            String module=moduleFor(path);if(module==null)return true;
            String access=moduleAccess.getOrDefault(module,"NONE");if(access.equals("NONE"))return false;
            boolean read=List.of("GET","HEAD","OPTIONS").contains(method);
            boolean personal=path.equals("/api/v1/video/preferences")||path.equals("/api/v1/users/me")||path.startsWith("/api/v1/fleet-records/preferences")||path.startsWith("/api/v1/telemetry/alert-settings");
            boolean assistantRead=(path.startsWith("/api/v1/assistant")||path.startsWith("/api/fleet-ai"))&&!path.contains("/actions");
            return read||personal||assistantRead||access.equals("WRITE");
        }
    }
    private final UserRepository users;private final FleetRecordRepository records;private final ObjectMapper mapper;private final com.trackpro.security.AccountTree tree;
    public WorkspaceAccessService(UserRepository users,FleetRecordRepository records,ObjectMapper mapper,com.trackpro.security.AccountTree tree){this.users=users;this.records=records;this.mapper=mapper;this.tree=tree;}
    @Transactional(readOnly=true)
    public Optional<Snapshot> snapshot(UUID userId){
        var found=users.findById(userId);if(found.isEmpty()||!found.get().isEnabled())return Optional.empty();
        var user=found.get();var roles=com.trackpro.security.PlatformRoles.effective(user);
        var access=new LinkedHashMap<String,String>();boolean root=roles.contains("SUPER_ADMIN"),writer=root||user.getOrganisation()!=null&&(roles.contains("ADMIN")||roles.contains("TENANT_ADMIN")||roles.contains("FLEET_MANAGER"));MODULES.forEach(module->access.put(module,writer?"WRITE":"READ"));
        if(!root&&user.getAccessProfileId()!=null){
            var profile=records.findById(user.getAccessProfileId());
            if(profile.isEmpty()||!profile.get().isActive()||!profile.get().getRecordType().equals("OPS_ROLE_PROFILE"))MODULES.forEach(module->access.put(module,"NONE"));
            else {var payload=parse(profile.get().getPayload());MODULES.forEach(module->{String permission=payload.path(module+"Access").asText("NONE");access.put(module,List.of("NONE","READ","WRITE").contains(permission)?permission:"NONE");});}
        }
        if(!root&&user.getOrganisation()!=null){
            records.findByOrganisationIdAndRecordTypeOrderByUpdatedAtDesc(user.getOrganisation().getId(),"OPS_MODULE_POLICY").stream().filter(record->record.isActive()).findFirst().ifPresent(record->{var payload=parse(record.getPayload());MODULES.forEach(module->{if(!payload.path(module+"Enabled").asBoolean(false))access.put(module,"NONE");});});
        }
        // A profile can restrict a base role, but cannot turn a viewer or driver into a writer.
        if(!writer)access.replaceAll((module,permission)->permission.equals("WRITE")?"READ":permission);
        // Delegated platform routes are enabled only when their explicit capability boundary is implemented.
        // A platform role or a missing base role must never inherit ordinary tenant access as a fallback.
        if(!root&&(roles.isEmpty()||roles.contains("PLATFORM_ADMIN")))MODULES.forEach(module->access.put(module,"NONE"));
        if(!root&&user.getOrganisation()!=null&&!tree.active(user.getOrganisation().getId()))MODULES.forEach(module->access.put(module,"NONE"));
        return Optional.of(new Snapshot(user.getId(),user.getEmail(),roles,user.getTokenVersion(),Map.copyOf(access)));
    }
    private JsonNode parse(String json){try{return mapper.readTree(json);}catch(com.fasterxml.jackson.core.JsonProcessingException malformed){throw new IllegalStateException("Workspace access policy could not be read",malformed);}}
    public static String moduleFor(String path){
        if(path.startsWith("/api/v1/public/video-evidence/"))return null; // Public capabilities are revalidated by the evidence handler.
        if(path.startsWith("/api/v1/public/location-shares/"))return null; // Public token and expiry boundary enforced by its handler.
        if(path.equals("/api/v1/location-shares")||path.startsWith("/api/v1/location-shares/"))return "control";
        if(path.startsWith("/api/v1/reports/fuel-"))return "fuel";
        if(path.startsWith("/api/v1/workspaces/")){String module=path.substring("/api/v1/workspaces/".length()).split("/")[0];return Set.of("control","video","maintenance").contains(module)?module:"unmapped";}
        if(path.startsWith("/api/v1/accounts/")&&path.endsWith("/devices"))return "control";
        if(path.equals("/api/v1/accounts")||path.startsWith("/api/v1/accounts/"))return null; // Explicit control-plane capabilities are enforced by scoped account services.
        if(path.startsWith("/api/v1/directory/")){String module=path.substring("/api/v1/directory/".length()).split("/")[0];return MODULES.contains(module)?module:"unmapped";}
        if(path.equals("/api/v1/licences")||path.startsWith("/api/v1/licences/"))return null; // Explicit catalogue/inventory capability checks live in the gateway.
        if(path.startsWith("/api/v1/sms/devices/"))return "control";
        if(path.startsWith("/api/v1/report-schedules"))return "reports";
        if(path.startsWith("/api/v1/assistant/actions")||path.startsWith("/api/fleet-ai/actions"))return "maintenance";
        if(path.startsWith("/api/v1/drivers/")&&(path.contains("/scorecard")||path.contains("/score"))||path.startsWith("/api/v1/orgs/")&&(path.contains("/scorecard")||path.endsWith("/drivers/leaderboard")))return "video";
        if(path.startsWith("/api/v1/admin/")||path.startsWith("/actuator/")||path.startsWith("/api/v1/webhooks/")||path.startsWith("/api/v1/sms/inbound"))return null;
        if(path.startsWith("/api/v1/operations/")){
            String module=path.substring("/api/v1/operations/".length()).split("/")[0];if(module.equals("schema")){String[] pieces=path.split("/");module=pieces.length>5?pieces[5]:"";}
            if(List.of("roles","modules").contains(module))return null;
            if(List.of("fuel-rules","fuel-cards","calibration").contains(module))return "fuel";
            if(List.of("video-rules","camera-data","storage").contains(module))return "video";
            return module.equals("sims")?"control":"maintenance";
        }
        if(path.startsWith("/api/v1/reports/fuel-")||path.startsWith("/api/v1/fuel")||path.startsWith("/api/v1/telemetry/fuel"))return "fuel";
        if(path.startsWith("/api/v1/reports/video-")||path.startsWith("/api/v1/video")||path.startsWith("/api/v1/dashcams")||path.startsWith("/api/v1/scorecards")||path.startsWith("/api/v1/driver-scores"))return "video";
        if(path.startsWith("/api/v1/reports/maintenance-")||List.of("maintenance","documents","document-files","expenses","vendors","consigners","elock","tyres").stream().anyMatch(module->path.startsWith("/api/v1/"+module)))return "maintenance";
        if(path.startsWith("/api/v1/reports/"))return "reports";
        if(path.startsWith("/api/v1/playback")||path.startsWith("/api/v1/trips")||path.startsWith("/api/v1/routes"))return "history";
        if(path.startsWith("/api/v1/fleet-records/")){String type=path.substring("/api/v1/fleet-records/".length()).split("/")[0];return switch(type){case "maintenance-schedule"->"maintenance";case "report-schedule"->"reports";case "trip-schedule"->"history";case "branding","preferences"->"settings";default->"control";};}
        if(path.startsWith("/api/v1/users/"))return "settings";
        if(List.of("/api/v1/devices","/api/v1/drivers","/api/v1/geofences","/api/v1/places","/api/v1/alert-rules","/api/v1/locations","/api/v1/live-tracking","/api/v1/telemetry","/api/v1/dashboard","/api/v1/realtime","/api/v1/assistant","/api/fleet-ai","/api/v1/fleet-records","/api/v1/geocode").stream().anyMatch(prefix->path.equals(prefix)||path.startsWith(prefix+"/")))return "control";
        return "unmapped";
    }
}
