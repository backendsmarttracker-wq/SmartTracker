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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class AuthFlowIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.trackpro.security.AuthAbuseGuard abuse;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;
    @Autowired com.trackpro.repository.UserRepository users;
    @Autowired com.trackpro.repository.RoleRepository roles;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;

    @Test
    void loginRefreshLogoutFlow() throws Exception {
        String password=java.util.UUID.randomUUID().toString();
        var user=new com.trackpro.model.UserEntity();user.setEmail("auth-"+java.util.UUID.randomUUID()+"@example.test");user.setDisplayName("Auth test");
        user.setPasswordHash(encoder.encode(password));user.setRoles(new java.util.LinkedHashSet<>(java.util.List.of(roles.findByName(com.trackpro.model.RoleName.VIEWER).orElseThrow())));users.save(user);
        String loginBody=objectMapper.writeValueAsString(java.util.Map.of("email",user.getEmail(),"password",password));
        var loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String accessToken = loginJson.get("accessToken").asText();
        String refreshToken = loginJson.get("refreshToken").asText();

        assertThat(accessToken).isNotBlank();
        assertThat(refreshToken).isNotBlank();

        String refreshBody = objectMapper.writeValueAsString(objectMapper.createObjectNode().put("refreshToken", refreshToken));
        var refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode refreshJson = objectMapper.readTree(refreshResult.getResponse().getContentAsString());
        String refreshToken2 = refreshJson.get("refreshToken").asText();
        assertThat(refreshToken2).isNotBlank();
        assertThat(refreshToken2).isNotEqualTo(refreshToken);

        String logoutBody = objectMapper.writeValueAsString(objectMapper.createObjectNode().put("refreshToken", refreshToken2));
        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logoutBody))
                .andExpect(status().isOk());

        String refreshBodyAfterLogout = objectMapper.writeValueAsString(objectMapper.createObjectNode().put("refreshToken", refreshToken2));
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBodyAfterLogout))
                .andExpect(status().isUnauthorized());
    }
}
