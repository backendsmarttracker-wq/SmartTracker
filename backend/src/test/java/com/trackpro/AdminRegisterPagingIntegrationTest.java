package com.trackpro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.RoleName;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Admin registers page on the server: bounded page size, search across the whole register, paged audit log. */
@SpringBootTest
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class AdminRegisterPagingIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.trackpro.security.AuthAbuseGuard abuse;
    @Autowired com.trackpro.repository.UserRepository users;
    @Autowired com.trackpro.repository.RoleRepository roles;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    String token() throws Exception {
        String password = UUID.randomUUID().toString();
        var user = new com.trackpro.model.UserEntity();
        user.setEmail("register-" + UUID.randomUUID() + "@example.test");
        user.setDisplayName("Register test");
        user.setPasswordHash(encoder.encode(password));
        user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.SUPER_ADMIN).orElseThrow())));
        users.saveAndFlush(user);
        var login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", user.getEmail(), "password", password)))).andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(login.getResponse().getContentAsString()).get("accessToken").asText();
    }

    @Test void deviceRegisterSearchesTheWholeRegisterWithABoundedPage() throws Exception {
        String auth = token();
        var pack=RegistrationLicenceFixture.issue(jdbc,com.trackpro.service.DefaultTenant.ID,1);
        String imei = "37" + String.format("%013d", Math.abs(new Random().nextLong()) % 10000000000000L);
        mvc.perform(post("/api/v1/devices").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("imei",imei,"name","Register vehicle","licencePackId",pack)))).andExpect(status().isOk());

        var page = json.readTree(mvc.perform(get("/api/v1/admin/devices").param("size", "500").param("search", imei.substring(4))
                .header("Authorization", auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1, page.get("totalElements").asLong());
        assertEquals(imei, page.get("content").get(0).get("imei").asText());
        assertTrue(page.toString().contains("\"size\":200"), "page size is capped at 200");

        var none = json.readTree(mvc.perform(get("/api/v1/admin/devices").param("search", imei.substring(4)).param("status", "NoSuchStatus")
                .header("Authorization", auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(0, none.get("totalElements").asLong());
        var plated = json.readTree(mvc.perform(get("/api/v1/admin/devices").param("search", imei.substring(4)).param("plated", "true")
                .header("Authorization", auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(0, plated.get("totalElements").asLong(), "a device without a plate is not a vehicle");
        var otherAccount = json.readTree(mvc.perform(get("/api/v1/admin/devices").param("search", imei.substring(4)).param("organisationId", UUID.randomUUID().toString())
                .header("Authorization", auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(0, otherAccount.get("totalElements").asLong(), "the account filter narrows the register");
    }

    @Test void auditLogIsPaged() throws Exception {
        String auth = token();
        var page = json.readTree(mvc.perform(get("/api/v1/admin/platform/audit-log").param("size", "500").header("Authorization", auth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertTrue(page.get("content").isArray());
        assertTrue(page.toString().contains("\"size\":200"), "page size is capped at 200");
    }
}
