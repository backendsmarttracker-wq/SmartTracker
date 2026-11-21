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
class PlaceIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder;
    String admin() {
        String id = UUID.randomUUID().toString(); var account = new OrganisationEntity();
        account.setName("Places " + id); account.setSlug("places-" + id); account.setAdminEmail(id + "@example.test"); account.setStatus("Active"); account.setVehicleLimit(50); account = organisations.saveAndFlush(account);
        var user = new UserEntity(); user.setEmail("admin-" + id + "@example.test"); user.setDisplayName("Admin"); user.setPasswordHash(encoder.encode(id)); user.setEnabled(true); user.setOrganisation(account); user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow()))); user = users.saveAndFlush(user);
        return "Bearer " + jwt.createAccessToken(new TrackProUserPrincipal(user.getId(), user.getEmail(), "", true, PlatformRoles.effective(user)), Instant.now());
    }
    Map<String, Object> payload() { return new HashMap<>(Map.of("name", "Depot", "category", "depot", "icon", "warehouse", "color", "#2563eb", "latitude", -1.2921, "longitude", 36.8219, "radiusM", 100, "notes", "Main depot", "active", true)); }
    @Test void crudIsTenantScopedAndPreservesFields() throws Exception {
        String auth = admin(), other = admin(); var data = payload();
        var response = http.perform(post("/api/v1/places").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data))).andReturn().getResponse(); assertEquals(201, response.getStatus(), response.getContentAsString());
        String id = mapper.readTree(response.getContentAsString()).path("id").asText();
        assertEquals(200, http.perform(get("/api/v1/places/" + id).header("Authorization", auth)).andReturn().getResponse().getStatus());
        data.put("latitude", 0); data.put("notes", "Edited");
        response = http.perform(put("/api/v1/places/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data))).andReturn().getResponse(); assertEquals(200, response.getStatus(), response.getContentAsString());
        var updated = mapper.readTree(response.getContentAsString()); assertEquals(0, updated.path("latitude").asDouble()); assertEquals("Edited", updated.path("notes").asText()); assertEquals("warehouse", updated.path("icon").asText());
        assertTrue(mapper.readTree(http.perform(get("/api/v1/places").header("Authorization", other)).andReturn().getResponse().getContentAsString()).isEmpty());
        assertEquals(404, http.perform(get("/api/v1/places/" + id).header("Authorization", other)).andReturn().getResponse().getStatus());
        assertEquals(404, http.perform(put("/api/v1/places/" + id).header("Authorization", other).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data))).andReturn().getResponse().getStatus());
        assertEquals(404, http.perform(delete("/api/v1/places/" + id).header("Authorization", other)).andReturn().getResponse().getStatus());
        assertEquals(204, http.perform(delete("/api/v1/places/" + id).header("Authorization", auth)).andReturn().getResponse().getStatus());
    }
    @Test void invalidCoordinatesRadiusColourAndBlankNameAreRejected() throws Exception {
        String auth = admin();
        for (var invalid : List.of(Map.entry("latitude", (Object)91), Map.entry("longitude", (Object)(-181)), Map.entry("radiusM", (Object)(-1)), Map.entry("radiusM", (Object)50001), Map.entry("color", (Object)"red"), Map.entry("name", (Object)" "))) {
            var data = payload(); data.put(invalid.getKey(), invalid.getValue());
            var response = http.perform(post("/api/v1/places").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(data))).andReturn().getResponse(); assertEquals(400, response.getStatus(), response.getContentAsString()); assertFalse(mapper.readTree(response.getContentAsString()).path("details").isNull());
        }
        assertEquals("control", com.trackpro.service.WorkspaceAccessService.moduleFor("/api/v1/places"));
    }
}
