package com.trackpro;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class GeofenceIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder;

    String admin() {
        var account = new OrganisationEntity(); String id = UUID.randomUUID().toString();
        account.setName("Zones " + id); account.setSlug("zones-" + id); account.setAdminEmail(id + "@example.test"); account.setStatus("Active"); account.setVehicleLimit(50);
        account = organisations.saveAndFlush(account);
        var user = new UserEntity(); user.setEmail("admin-" + id + "@example.test"); user.setDisplayName("Admin"); user.setPasswordHash(encoder.encode(id)); user.setEnabled(true); user.setOrganisation(account);
        user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow()))); user = users.saveAndFlush(user);
        return "Bearer " + jwt.createAccessToken(new TrackProUserPrincipal(user.getId(), user.getEmail(), "", true, PlatformRoles.effective(user)), Instant.now());
    }
    Map<String, Object> polygon(String coordinates) {
        return new HashMap<>(Map.of("name", "Depot", "geofenceType", "POLYGON", "severity", "LOW", "color", "#2563eb", "geometryJson", "{\"type\":\"Polygon\",\"coordinates\":" + coordinates + "}"));
    }
    @Test void createEditToggleDeleteAndTenantIsolation() throws Exception {
        String auth = admin(), other = admin();
        var body = polygon("[[[3,6],[4,6],[4,7],[3,7],[3,6]]]");
        var created = http.perform(post("/api/v1/geofences").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse();
        assertEquals(201, created.getStatus(), created.getContentAsString());
        String id = mapper.readTree(created.getContentAsString()).path("id").asText();
        body.put("name", "Updated depot"); body.put("active", false);
        var edited = http.perform(put("/api/v1/geofences/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse();
        assertEquals(200, edited.getStatus(), edited.getContentAsString());
        var saved = mapper.readTree(edited.getContentAsString()); assertEquals("Updated depot", saved.path("name").asText()); assertFalse(saved.path("active").asBoolean()); assertEquals("#2563eb", saved.path("color").asText());
        assertEquals(404, http.perform(put("/api/v1/geofences/" + id).header("Authorization", other).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse().getStatus());
        assertEquals(404, http.perform(delete("/api/v1/geofences/" + id).header("Authorization", other)).andReturn().getResponse().getStatus());
        assertEquals(200, http.perform(patch("/api/v1/geofences/" + id + "/active").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}")).andReturn().getResponse().getStatus());
        var list = mapper.readTree(http.perform(get("/api/v1/geofences").header("Authorization", other)).andReturn().getResponse().getContentAsString()); assertTrue(list.isEmpty());
        assertEquals(204, http.perform(delete("/api/v1/geofences/" + id).header("Authorization", auth)).andReturn().getResponse().getStatus());
    }
    @Test void rejectsPointOnlyCrossingDegenerateAndOutOfBoundsOutlines() throws Exception {
        String auth = admin();
        for (String coordinates : List.of("[3,6]", "[[[3,6],[4,7],[4,6],[3,7],[3,6]]]", "[[[3,6],[3,6],[3,6]]]", "[[[181,6],[4,6],[4,7],[181,6]]]")) {
            var response = http.perform(post("/api/v1/geofences").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(polygon(coordinates)))).andReturn().getResponse();
            assertEquals(400, response.getStatus(), response.getContentAsString()); assertTrue(mapper.readTree(response.getContentAsString()).path("details").isArray());
        }
    }
    @Test void validatesCircleRadiusAndCoordinatesAndAllowsZeroCoordinate() throws Exception {
        String auth = admin();
        for (double radius : new double[]{0, 19, 50001, 20, 50000}) {
            var response = http.perform(post("/api/v1/geofences").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("name", "Circle", "geofenceType", "CIRCLE", "centerLat", 0, "centerLng", 0, "radiusM", radius)))).andReturn().getResponse();
            assertEquals(radius >= 20 && radius <= 50000 ? 201 : 400, response.getStatus(), response.getContentAsString());
        }
    }

    @Autowired com.trackpro.service.DefaultTenant defaultTenant;
    String rootWithoutAccount() {
        String id = UUID.randomUUID().toString();
        var user = new UserEntity(); user.setEmail("root-" + id + "@example.test"); user.setDisplayName("Root"); user.setPasswordHash(encoder.encode(id)); user.setEnabled(true);
        user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.PLATFORM_SUPER_ADMIN).orElseThrow()))); user = users.saveAndFlush(user);
        return "Bearer " + jwt.createAccessToken(new TrackProUserPrincipal(user.getId(), user.getEmail(), "", true, PlatformRoles.effective(user)), Instant.now());
    }
    @Test void platformAdminWithoutAccountCreatesInDefaultOrSelectedAccount() throws Exception {
        defaultTenant.ensure();
        String root = rootWithoutAccount();
        var created = http.perform(post("/api/v1/geofences").header("Authorization", root).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(polygon("[[[3,6],[4,6],[4,7],[3,7],[3,6]]]")))).andReturn().getResponse();
        assertEquals(201, created.getStatus(), created.getContentAsString());
        assertEquals(com.trackpro.service.DefaultTenant.ID.toString(), mapper.readTree(created.getContentAsString()).path("organisationId").asText());
        var account = new OrganisationEntity(); String id = UUID.randomUUID().toString();
        account.setName("Client " + id); account.setSlug("client-" + id); account.setAdminEmail(id + "@example.test"); account.setStatus("Active"); account.setVehicleLimit(5);
        account = organisations.saveAndFlush(account);
        var body = polygon("[[[3,6],[4,6],[4,7],[3,7],[3,6]]]"); body.put("organisationId", account.getId().toString());
        var forClient = http.perform(post("/api/v1/geofences").header("Authorization", root).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse();
        assertEquals(201, forClient.getStatus(), forClient.getContentAsString());
        assertEquals(account.getId().toString(), mapper.readTree(forClient.getContentAsString()).path("organisationId").asText());
        var place = http.perform(post("/api/v1/places").header("Authorization", root).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", "Yard", "latitude", 6.5, "longitude", 3.35, "organisationId", account.getId().toString())))).andReturn().getResponse();
        assertEquals(201, place.getStatus(), place.getContentAsString());
        var listed = mapper.readTree(http.perform(get("/api/v1/places?organisationId=" + account.getId()).header("Authorization", root)).andReturn().getResponse().getContentAsString());
        assertEquals(1, listed.size()); assertEquals(account.getName(), listed.get(0).path("organisationName").asText());
        // A tenant admin cannot write into another account.
        var foreign = http.perform(post("/api/v1/geofences").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse();
        assertEquals(403, foreign.getStatus(), foreign.getContentAsString());
    }
}
