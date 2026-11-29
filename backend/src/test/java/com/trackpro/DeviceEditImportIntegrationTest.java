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

/** Account admins import vehicles from CSV rows (each validated, rejections reported) and edit plate, SIM, carrier, icon. */
@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class DeviceEditImportIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder;

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    UUID registrationAccount;
    String adminToken() {
        var account = new OrganisationEntity();
        String id = UUID.randomUUID().toString();
        account.setName("Import " + id); account.setSlug("imp-" + id); account.setAdminEmail("a-" + id + "@example.test");
        account.setStatus("Active"); account.setVehicleLimit(50);
        account = organisations.saveAndFlush(account);
        registrationAccount=account.getId();
        var user = new UserEntity();
        user.setEmail("admin-" + id + "@example.test"); user.setDisplayName("Admin"); user.setPasswordHash(encoder.encode(id));
        user.setEnabled(true); user.setOrganisation(account);
        user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow())));
        user = users.saveAndFlush(user);
        return "Bearer " + jwt.createAccessToken(new TrackProUserPrincipal(user.getId(), user.getEmail(), "", true, PlatformRoles.effective(user)), Instant.now());
    }

    static String imei() { return "55" + String.format("%013d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10_000_000_000_000L)); }

    @Test void importReportsEachRowAndEditUpdatesVehicleFields() throws Exception {
        String auth = adminToken();
        String good = imei();
        var pack=RegistrationLicenceFixture.issue(jdbc,registrationAccount,2);
        var rows = List.of(
                Map.of("imei", good, "vehiclePlate", "KJA 123 AB", "simNumber", "0803 123 4567", "mobileCarrier", "MTN", "licencePackId",pack),
                Map.of("imei", "12AB", "vehiclePlate", "BAD 1"),
                Map.of("imei", good, "vehiclePlate", "DUPLICATE", "licencePackId",pack));
        var result = http.perform(post("/api/v1/devices/import").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("rows", rows)))).andReturn().getResponse();
        assertEquals(200, result.getStatus(), result.getContentAsString());
        var body = mapper.readTree(result.getContentAsString());
        assertEquals(1, body.path("created").asInt());
        assertEquals(2, body.path("failed").size());
        assertEquals(3, body.path("failed").get(0).path("row").asInt(), "row numbers count the CSV header");
        assertTrue(body.path("failed").get(1).path("message").asText().toLowerCase().contains("already"), body.toString());

        var page = mapper.readTree(http.perform(get("/api/v1/devices").param("search", good).header("Authorization", auth)).andReturn().getResponse().getContentAsString());
        var device = page.path("content").get(0);
        assertEquals("KJA 123 AB", device.path("vehiclePlate").asText());
        assertEquals("0803 123 4567", device.path("simNumber").asText());
        assertEquals("MTN", device.path("mobileCarrier").asText());
        String id = device.path("id").asText();

        var edit = Map.of("name", "Delivery truck", "vehiclePlate", "KJA 999 ZZ", "simNumber", "0806 000 1111",
                "mobileCarrier", "Airtel Nigeria", "objectIcon", "truck", "notes", "");
        var edited = http.perform(put("/api/v1/devices/" + id).header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(edit))).andReturn().getResponse();
        assertEquals(200, edited.getStatus(), edited.getContentAsString());
        var after = mapper.readTree(edited.getContentAsString());
        assertEquals("Delivery truck", after.path("name").asText());
        assertEquals("KJA 999 ZZ", after.path("vehiclePlate").asText());
        assertEquals("0806 000 1111", after.path("simNumber").asText());
        assertEquals("Airtel Nigeria", after.path("mobileCarrier").asText());
        assertEquals("truck", after.path("objectIcon").asText());

        assertEquals(400, http.perform(put("/api/v1/devices/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", "X", "objectIcon", "spaceship")))).andReturn().getResponse().getStatus());
        assertEquals(400, http.perform(put("/api/v1/devices/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("name", "X", "simNumber", "call me")))).andReturn().getResponse().getStatus());
    }
}
