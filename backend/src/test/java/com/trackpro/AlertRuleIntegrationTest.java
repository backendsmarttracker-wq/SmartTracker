package com.trackpro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertRuleConfig;
import com.trackpro.alert.service.AlertService;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.service.AlertRuleService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class AlertRuleIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @org.springframework.test.context.bean.override.mockito.MockitoBean ControlReauthTokens reauth;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired OrganisationRepository accounts; @Autowired UserRepository users;
    @Autowired RoleRepository roles; @Autowired DeviceRepository devices; @Autowired GeofenceRepository geofences; @Autowired PlaceRepository places;
    @Autowired JwtService jwt; @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired AlertRuleService ruleService; @Autowired AlertRuleRepository rules; @Autowired AlertService alertService;
    @Autowired AlertRuleConfig ruleConfig; @Autowired com.trackpro.alert.service.AlertEmailOutbox emailOutbox; @Autowired JdbcTemplate jdbc;

    OrganisationEntity account(OrganisationEntity parent, boolean seed) {
        var row = new OrganisationEntity(); row.setName("Rules " + UUID.randomUUID()); row.setSlug("rules-" + UUID.randomUUID());
        row.setAdminEmail("contact@example.test"); row.setVehicleLimit(20); if (parent != null) row.setParentId(parent.getId());
        row = accounts.saveAndFlush(row);
        if (seed) ruleService.seedDefaults(row);
        return row;
    }
    UserEntity user(RoleName role, OrganisationEntity account) {
        var row = new UserEntity(); row.setEmail("rules-" + UUID.randomUUID() + "@example.test"); row.setDisplayName("Rules user");
        row.setPasswordHash(encoder.encode(UUID.randomUUID().toString())); row.setEnabled(true); row.setOrganisation(account);
        row.setRoles(new LinkedHashSet<>(List.of(roles.findByName(role).orElseThrow()))); return users.saveAndFlush(row);
    }
    String token(UserEntity user) { return "Bearer " + jwt.createAccessToken(new TrackProUserPrincipal(user.getId(), user.getEmail(), "", true, user.getRoles().stream().map(r -> r.getName().name()).toList()), Instant.now()); }
    DeviceEntity device(OrganisationEntity account, String type) {
        var d = new DeviceEntity(); d.setImei("35" + String.format("%013d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10000000000000L)));
        d.setName("Vehicle " + UUID.randomUUID()); d.setOrganisation(account); if (type != null) d.setDeviceType(type); return devices.saveAndFlush(d);
    }
    GeofenceEntity zone(OrganisationEntity account) {
        var g = new GeofenceEntity(); g.setOrganisation(account); g.setName("Zone " + UUID.randomUUID()); g.setGeofenceType(GeofenceEntity.GeofenceType.CIRCLE);
        g.setCenterLat(6.5); g.setCenterLng(3.4); g.setRadiusM(200.0); g.setGeometryJson("{\"type\":\"Point\",\"coordinates\":[3.4,6.5]}"); return geofences.saveAndFlush(g);
    }
    PlaceEntity place(OrganisationEntity account) {
        var p = new PlaceEntity(); p.setOrganisationId(account.getId()); p.setName("Depot " + UUID.randomUUID()); p.setLatitude(6.5); p.setLongitude(3.4); p.setRadiusM(100); return places.saveAndFlush(p);
    }
    JsonNode json(MvcResult result) throws Exception { return mapper.readTree(result.getResponse().getContentAsString()); }
    MvcResult send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String auth, Object body) throws Exception {
        request.header("Authorization", auth);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return http.perform(request).andReturn();
    }
    Map<String, Object> rule(String type, Map<String, Object> conditions, List<?> vehicles) {
        var body = new LinkedHashMap<String, Object>();
        body.put("name", " Rule " + type + " "); body.put("type", type); body.put("enabled", true); body.put("conditions", conditions);
        body.put("vehicleIds", vehicles); body.put("notifyWeb", true); body.put("notifyEmail", false); body.put("emails", List.of()); body.put("cooldownMinutes", 10);
        return body;
    }
    int alerts(DeviceEntity device, AlertType type) {
        return jdbc.queryForObject("SELECT count(*) FROM device_alerts WHERE device_id=? AND alert_type=?", Integer.class, device.getId(), type.name());
    }
    void fire(DeviceEntity device, AlertType type, Instant at) { fire(device, type, at, null, null, null); }
    void fire(DeviceEntity device, AlertType type, Instant at, UUID zone, UUID place, Double speed) {
        alertService.fire(AlertEvent.builder().deviceId(device.getId()).imei(device.getImei()).alertType(type).severity(AlertSeverity.MEDIUM)
                .message(type + " fixture").alertTime(at).latitude(6.5).longitude(3.4).speedKph(speed).relatedGeofenceId(zone).relatedPlaceId(place).build());
    }
    void license(DeviceEntity device) {
        var admin = user(RoleName.TENANT_ADMIN, device.getOrganisation()); var pack = UUID.randomUUID(); var now = java.sql.Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,revoked,created_by,created_at) VALUES(?,?,'ADVANCED_AI',86400,false,?,?)", pack, device.getOrganisation().getId(), admin.getId(), now);
        jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,device_id,remaining_seconds,expires_at,assigned_at) VALUES(?,?,?,?,86400,?,?)", UUID.randomUUID(), pack, pack, device.getId(), java.sql.Timestamp.from(Instant.now().plusSeconds(86400)), now);
    }
    void disableDefault(OrganisationEntity account, AlertType type) {
        rules.findAll().stream().filter(r -> r.getOrganisationId().equals(account.getId()) && r.getType().equals(type.name()))
                .forEach(r -> { r.setEnabled(false); rules.saveAndFlush(r); });
        ruleConfig.invalidate(account.getId());
    }

    @Test void typesCatalogueCoversEveryAlertType() throws Exception {
        var account = account(null, true); var viewer = user(RoleName.VIEWER, account);
        var types = json(send(get("/api/v1/alert-rules/types"), token(viewer), null));
        assertEquals(AlertType.values().length, types.size());
        var byType = new HashMap<String, JsonNode>(); types.forEach(t -> byType.put(t.path("type").asText(), t));
        assertEquals(100, byType.get("OVERSPEED").path("defaults").path("speedKph").asInt());
        assertTrue(byType.get("POI_ENTER").path("conditionFields").toString().contains("placeIds"));
        assertEquals("Zones & places", byType.get("POI_EXIT").path("category").asText());
        for (String added : List.of("DEVICE_TAMPER", "TOWING", "GPS_JAMMING", "POWER_RESTORED")) assertTrue(byType.containsKey(added), added);
    }

    @Test void crudValidatesFieldsAndKeepsAccountsApart() throws Exception {
        var own = account(null, true); var other = account(null, true);
        var admin = token(user(RoleName.TENANT_ADMIN, own)); var foreignAdmin = token(user(RoleName.TENANT_ADMIN, other)); var viewer = token(user(RoleName.VIEWER, own));
        var vehicle = device(own, null); var foreignVehicle = device(other, null); var foreignZone = zone(other); var foreignPlace = place(other);

        var created = send(post("/api/v1/alert-rules"), admin, rule("OVERSPEED", Map.of("speedKph", 80, "placeIds", List.of(foreignPlace.getId().toString())), List.of(vehicle.getId())));
        assertEquals(201, created.getResponse().getStatus(), created.getResponse().getContentAsString());
        var body = json(created); String id = body.path("id").asText();
        assertEquals("Rule OVERSPEED", body.path("name").asText());
        assertEquals(80, body.path("conditions").path("speedKph").asInt());
        assertTrue(body.path("conditions").path("placeIds").isMissingNode(), "fields the type does not use are dropped");
        assertEquals(own.getId().toString(), body.path("organisationId").asText());
        assertEquals(own.getName(), body.path("organisationName").asText());

        var invalid = new LinkedHashMap<Map<String, Object>, String>();
        invalid.put(rule("OVERSPEED", Map.of("speedKph", 400), List.of()), "speedKph");
        invalid.put(rule("OVERSPEED", Map.of("unknownKey", 1), List.of()), "conditions.unknownKey");
        invalid.put(rule("NOT_A_TYPE", Map.of(), List.of()), "type");
        invalid.put(rule("IDLE_EXCEEDED", Map.of("minutes", 0), List.of()), "minutes");
        invalid.put(rule("SOS", Map.of("schedule", Map.of("days", List.of(8), "start", "08:00", "end", "17:00")), List.of()), "schedule.days");
        invalid.put(rule("SOS", Map.of("schedule", Map.of("days", List.of(1), "start", "8am", "end", "17:00")), List.of()), "schedule.start");
        invalid.put(rule("OVERSPEED", Map.of(), List.of(foreignVehicle.getId())), "vehicleIds");
        invalid.put(rule("GEOFENCE_ENTER", Map.of("geofenceIds", List.of(foreignZone.getId().toString())), List.of()), "geofenceIds");
        invalid.put(rule("POI_ENTER", Map.of("placeIds", List.of(foreignPlace.getId().toString())), List.of()), "placeIds");
        invalid.put(rule("DASHCAM_ALERT", Map.of(), List.of(vehicle.getId())), "vehicleIds");
        var blank = rule("SOS", Map.of(), List.of()); blank.put("name", " "); invalid.put(blank, "name");
        var badEmail = rule("SOS", Map.of(), List.of()); badEmail.put("emails", List.of("not-an-email")); invalid.put(badEmail, "mails");
        var cooldown = rule("SOS", Map.of(), List.of()); cooldown.put("cooldownMinutes", 2000); invalid.put(cooldown, "ooldown");
        for (var entry : invalid.entrySet()) {
            var response = send(post("/api/v1/alert-rules"), admin, entry.getKey()).getResponse();
            assertEquals(400, response.getStatus(), entry.getValue() + ": " + response.getContentAsString());
            assertTrue(response.getContentAsString().contains(entry.getValue()), entry.getValue() + " not named in " + response.getContentAsString());
        }

        var update = rule("OVERSPEED", Map.of("speedKph", 90), List.of());
        var updated = send(put("/api/v1/alert-rules/" + id), admin, update);
        assertEquals(200, updated.getResponse().getStatus(), updated.getResponse().getContentAsString());
        assertEquals(90, json(updated).path("conditions").path("speedKph").asInt());
        var patched = json(send(patch("/api/v1/alert-rules/" + id + "/enabled"), admin, Map.of("enabled", false)));
        assertFalse(patched.path("enabled").asBoolean());

        var listed = json(send(get("/api/v1/alert-rules").param("type", "OVERSPEED"), viewer, null));
        assertEquals(2, listed.size(), "seeded default plus the new rule");
        assertFalse(json(send(get("/api/v1/alert-rules"), foreignAdmin, null)).toString().contains(id));
        assertEquals(403, send(get("/api/v1/alert-rules").param("organisationId", own.getId().toString()), foreignAdmin, null).getResponse().getStatus());
        assertEquals(404, send(put("/api/v1/alert-rules/" + id), foreignAdmin, update).getResponse().getStatus());
        assertEquals(404, send(delete("/api/v1/alert-rules/" + id), foreignAdmin, null).getResponse().getStatus());
        var otherAccount = rule("SOS", Map.of(), List.of()); otherAccount.put("organisationId", other.getId());
        assertEquals(403, send(post("/api/v1/alert-rules"), admin, otherAccount).getResponse().getStatus());

        assertEquals(403, send(post("/api/v1/alert-rules"), viewer, rule("SOS", Map.of(), List.of())).getResponse().getStatus());
        assertEquals(403, send(patch("/api/v1/alert-rules/" + id + "/enabled"), viewer, Map.of("enabled", true)).getResponse().getStatus());
        assertEquals(403, send(delete("/api/v1/alert-rules/" + id), viewer, null).getResponse().getStatus());
        assertEquals(204, send(delete("/api/v1/alert-rules/" + id), admin, null).getResponse().getStatus());
        assertEquals("control", com.trackpro.service.WorkspaceAccessService.moduleFor("/api/v1/alert-rules"));
    }

    @Test void parentAdministratorManagesChildAccountRules() throws Exception {
        var parent = account(null, true); var child = account(parent, true); var admin = token(user(RoleName.TENANT_ADMIN, parent));
        var vehicle = device(child, null); var childAdmin = token(user(RoleName.TENANT_ADMIN, child));
        var body = rule("SOS", Map.of(), List.of(vehicle.getId())); body.put("organisationId", child.getId());
        var created = send(post("/api/v1/alert-rules"), admin, body);
        assertEquals(201, created.getResponse().getStatus(), created.getResponse().getContentAsString());
        assertEquals(child.getId().toString(), json(created).path("organisationId").asText());
        body.put("organisationId", parent.getId());
        assertEquals(403, send(post("/api/v1/alert-rules"), childAdmin, body).getResponse().getStatus());
    }

    @Test void newAccountsGetTheDefaultRules() throws Exception {
        var root = token(user(RoleName.SUPER_ADMIN, null));
        var payload = Map.of("name", "Seeded account", "slug", "seeded-" + UUID.randomUUID(), "adminEmail", "seed@example.test", "plan", "Basic + AI", "vehicleLimit", 10);
        var created = send(post("/api/v1/accounts"), root, payload);
        assertEquals(201, created.getResponse().getStatus(), created.getResponse().getContentAsString());
        String account = json(created).path("id").asText();
        var seeded = json(send(get("/api/v1/alert-rules").param("organisationId", account), root, null));
        assertEquals(AlertType.values().length, seeded.size());
        var byType = new HashMap<String, JsonNode>(); seeded.forEach(r -> byType.put(r.path("type").asText(), r));
        assertTrue(byType.get("OVERSPEED").path("enabled").asBoolean());
        assertEquals(100, byType.get("OVERSPEED").path("conditions").path("speedKph").asInt());
        assertEquals(60, byType.get("DEVICE_OFFLINE").path("conditions").path("minutes").asInt());
        assertEquals(11.5, byType.get("LOW_EXTERNAL_BATTERY").path("conditions").path("voltage").asDouble());
        assertTrue(byType.get("POI_ENTER").path("enabled").asBoolean());
        assertTrue(byType.get("TOWING").path("enabled").asBoolean());
        for (String optIn : List.of("VIBRATION_SHOCK", "GPS_JAMMING", "POWER_RESTORED", "LOW_GPS_SIGNAL", "DOOR_OPEN"))
            assertFalse(byType.get(optIn).path("enabled").asBoolean(), optIn);
        ruleService.seedDefaults(accounts.findById(UUID.fromString(account)).orElseThrow());
        assertEquals(AlertType.values().length, rules.countByOrganisationId(UUID.fromString(account)), "seeding is idempotent");
    }

    @Test void onlyEnabledMatchingRulesCreateAlerts() {
        var account = account(null, true); var vehicle = device(account, null); var other = device(account, null);
        Instant now = Instant.now();
        fire(vehicle, AlertType.IGNITION_ON, now);
        assertEquals(1, alerts(vehicle, AlertType.IGNITION_ON));
        assertEquals("Ignition on", jdbc.queryForObject("SELECT alert_rule_name FROM device_alerts WHERE device_id=? AND alert_type='IGNITION_ON'", String.class, vehicle.getId()));
        fire(vehicle, AlertType.IGNITION_ON, now.plusSeconds(60));
        assertEquals(1, alerts(vehicle, AlertType.IGNITION_ON), "per-rule cooldown");
        fire(vehicle, AlertType.IGNITION_ON, now.plus(Duration.ofMinutes(11)));
        assertEquals(2, alerts(vehicle, AlertType.IGNITION_ON));
        disableDefault(account, AlertType.IGNITION_ON);
        fire(vehicle, AlertType.IGNITION_ON, now.plus(Duration.ofMinutes(30)));
        assertEquals(2, alerts(vehicle, AlertType.IGNITION_ON), "disabled rule generates nothing");
        fire(vehicle, AlertType.VIBRATION_SHOCK, now);
        assertEquals(0, alerts(vehicle, AlertType.VIBRATION_SHOCK), "opt-in types are off by default");

        // Vehicle filter
        var entity = new AlertRuleEntity(); entity.setOrganisationId(account.getId()); entity.setName("Door"); entity.setType("DOOR_OPEN"); entity.setVehicleIds(List.of(other.getId().toString())); entity.setNotifyEmail(true); entity.setEmails(List.of("ops@example.test"));
        rules.saveAndFlush(entity); ruleConfig.invalidate(account.getId());
        fire(vehicle, AlertType.DOOR_OPEN, now); fire(other, AlertType.DOOR_OPEN, now);
        assertEquals(0, alerts(vehicle, AlertType.DOOR_OPEN)); assertEquals(1, alerts(other, AlertType.DOOR_OPEN));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM alert_rule_email_deliveries d JOIN device_alerts a ON a.id=d.alert_id WHERE a.device_id=? AND d.recipient='ops@example.test'", Integer.class, other.getId()));
        // Provider is off in tests: the job is permitted by the rule (and the vehicle's licence), attempted, and kept for retry.
        license(other);
        for (int i = 0; i < 50 && emailOutbox.runOneRule(); i++) {}
        assertEquals("RETRY", jdbc.queryForObject("SELECT d.status FROM alert_rule_email_deliveries d JOIN device_alerts a ON a.id=d.alert_id WHERE a.device_id=?", String.class, other.getId()));
    }

    @Test void zoneFilterScheduleAndThresholdsGateAlerts() {
        var account = account(null, true); var vehicle = device(account, null); var limited = device(account, null);
        var watched = zone(account); var ignored = zone(account); Instant now = Instant.now();
        disableDefault(account, AlertType.GEOFENCE_ENTER);
        var zoneRule = new AlertRuleEntity(); zoneRule.setOrganisationId(account.getId()); zoneRule.setName("Watched zone"); zoneRule.setType("GEOFENCE_ENTER");
        zoneRule.setConditions(new com.trackpro.alert.dto.AlertRuleConditions(null, null, null, null, List.of(watched.getId().toString()), null, null));
        rules.saveAndFlush(zoneRule); ruleConfig.invalidate(account.getId());
        fire(vehicle, AlertType.GEOFENCE_ENTER, now, ignored.getId(), null, null);
        assertEquals(0, alerts(vehicle, AlertType.GEOFENCE_ENTER));
        fire(vehicle, AlertType.GEOFENCE_ENTER, now, watched.getId(), null, null);
        assertEquals(1, alerts(vehicle, AlertType.GEOFENCE_ENTER));

        // Schedule: a window on a different weekday never matches; an all-day window today does.
        disableDefault(account, AlertType.SOS);
        int today = now.atZone(AlertRuleConfig.DEFAULT_ZONE).getDayOfWeek().getValue();
        var sos = new AlertRuleEntity(); sos.setOrganisationId(account.getId()); sos.setName("Night SOS"); sos.setType("SOS");
        sos.setConditions(new com.trackpro.alert.dto.AlertRuleConditions(null, null, null, null, null, null, new com.trackpro.alert.dto.AlertRuleConditions.Schedule(List.of(today % 7 + 1), "00:00", "00:00")));
        rules.saveAndFlush(sos); ruleConfig.invalidate(account.getId());
        fire(vehicle, AlertType.SOS, now);
        assertEquals(0, alerts(vehicle, AlertType.SOS));
        sos.setConditions(new com.trackpro.alert.dto.AlertRuleConditions(null, null, null, null, null, null, new com.trackpro.alert.dto.AlertRuleConditions.Schedule(List.of(today), "00:00", "00:00")));
        rules.saveAndFlush(sos); ruleConfig.invalidate(account.getId());
        fire(vehicle, AlertType.SOS, now);
        assertEquals(1, alerts(vehicle, AlertType.SOS));

        // Thresholds: the lowest applicable rule threshold drives evaluation; each rule only matches above its own.
        var strict = new AlertRuleEntity(); strict.setOrganisationId(account.getId()); strict.setName("Strict"); strict.setType("OVERSPEED");
        strict.setVehicleIds(List.of(limited.getId().toString())); strict.setConditions(new com.trackpro.alert.dto.AlertRuleConditions(80.0, null, null, null, null, null, null));
        rules.saveAndFlush(strict); ruleConfig.invalidate(account.getId());
        assertEquals(80, ruleConfig.threshold(limited, AlertType.OVERSPEED, "speedKph").getAsDouble());
        assertEquals(100, ruleConfig.threshold(vehicle, AlertType.OVERSPEED, "speedKph").getAsDouble());
        fire(vehicle, AlertType.OVERSPEED, now, null, null, 90.0);
        fire(limited, AlertType.OVERSPEED, now, null, null, 90.0);
        assertEquals(0, alerts(vehicle, AlertType.OVERSPEED)); assertEquals(1, alerts(limited, AlertType.OVERSPEED));
        assertEquals("Strict", jdbc.queryForObject("SELECT alert_rule_name FROM device_alerts WHERE device_id=? AND alert_type='OVERSPEED'", String.class, limited.getId()));
    }

    @Test void devicesWithoutAnAccountKeepFiring() {
        var loose = new DeviceEntity(); loose.setImei("36" + String.format("%013d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10000000000000L))); loose.setName("Unassigned");
        loose = devices.saveAndFlush(loose);
        if (loose.getOrganisation() != null) return; // database default assigns the platform account
        fire(loose, AlertType.VIBRATION_SHOCK, Instant.now());
        assertEquals(1, alerts(loose, AlertType.VIBRATION_SHOCK));
    }
}
