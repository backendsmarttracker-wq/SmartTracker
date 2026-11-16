package com.trackpro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class DeviceApiIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.trackpro.security.AuthAbuseGuard abuse;
    @Autowired com.trackpro.repository.UserRepository users;
    @Autowired com.trackpro.repository.RoleRepository roles;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void createAndListDevices() throws Exception {
        String password=java.util.UUID.randomUUID().toString();
        var user=new com.trackpro.model.UserEntity();user.setEmail("devices-"+java.util.UUID.randomUUID()+"@example.test");user.setDisplayName("Device test");
        user.setPasswordHash(encoder.encode(password));user.setRoles(new java.util.LinkedHashSet<>(java.util.List.of(roles.findByName(com.trackpro.model.RoleName.SUPER_ADMIN).orElseThrow())));users.saveAndFlush(user);
        String loginBody=objectMapper.writeValueAsString(java.util.Map.of("email",user.getEmail(),"password",password));
        var loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginJson.get("accessToken").asText();

        String createBody = """
                {"imei":"123456789012345","name":"Truck 1"}
                """;
        var createResult = mockMvc.perform(post("/api/v1/devices")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        assertThat(created.get("id").asText()).isNotBlank();

        var listResult = mockMvc.perform(get("/api/v1/devices")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode listJson = objectMapper.readTree(listResult.getResponse().getContentAsString());
        assertThat(listJson.get("content").isArray()).isTrue();
        assertThat(listJson.get("content").size()).isGreaterThanOrEqualTo(1);
    }
}
