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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Platform super administrators share root authority but cannot manage the protected root, or remove their peers. */
@SpringBootTest @AutoConfigureMockMvc(print=MockMvcPrint.NONE) @ActiveProfiles("test")
class PlatformSuperAdminIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http;@Autowired ObjectMapper mapper;@Autowired UserRepository users;@Autowired RoleRepository roles;@Autowired JwtService jwt;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;

    UserEntity user(RoleName role){var row=new UserEntity();row.setEmail("super-"+UUID.randomUUID()+"@example.test");row.setDisplayName("Verification user");row.setPasswordHash(encoder.encode(UUID.randomUUID().toString()));row.setEnabled(true);row.setRoles(new LinkedHashSet<>(List.of(roles.findByName(role).orElseThrow())));return users.saveAndFlush(row);}
    String token(UserEntity user){return "Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now());}
    int status(org.springframework.test.web.servlet.RequestBuilder request)throws Exception{return http.perform(request).andReturn().getResponse().getStatus();}
    String body(Object value)throws Exception{return mapper.writeValueAsString(value);}

    @Test void platformSuperAdministratorCarriesRootAuthorityButIsNotProtected(){
        var platformSuper=user(RoleName.PLATFORM_SUPER_ADMIN);
        assertEquals(List.of("PLATFORM_SUPER_ADMIN","SUPER_ADMIN"),PlatformRoles.effective(platformSuper));
        assertTrue(PlatformRoles.isSuperAdmin(platformSuper));
        assertFalse(PlatformRoles.isProtected(platformSuper));
        assertFalse(PlatformRoles.isProtectedSession(PlatformRoles.effective(platformSuper)));
        assertTrue(PlatformRoles.isProtectedSession(PlatformRoles.effective(user(RoleName.SUPER_ADMIN))));
    }

    @Test void platformSuperAdministratorCreatesPeersButCannotRemoveThem()throws Exception{
        String auth=token(user(RoleName.PLATFORM_SUPER_ADMIN));
        var request=new LinkedHashMap<String,Object>();request.put("email","peer-"+UUID.randomUUID()+"@example.test");request.put("displayName","Peer");request.put("password","Correct-Horse-Battery-9");request.put("role","PLATFORM_SUPER_ADMIN");
        var created=http.perform(post("/api/v1/admin/users").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andReturn();
        assertEquals(201,created.getResponse().getStatus(),created.getResponse().getContentAsString());
        UUID peer=UUID.fromString(mapper.readTree(created.getResponse().getContentAsString()).path("id").asText());
        assertEquals(403,status(patch("/api/v1/admin/users/"+peer+"/enabled").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("enabled",false)))));
        assertEquals(403,status(delete("/api/v1/admin/users/"+peer).header("Authorization",auth)));
        assertTrue(users.findById(peer).orElseThrow().isEnabled());
        request.put("email","owner-"+UUID.randomUUID()+"@example.test");request.put("role","SUPER_ADMIN");
        assertEquals(400,status(post("/api/v1/admin/users").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))));
    }

    @Test void onlyTheProtectedRootRemovesPlatformSuperAdministrators()throws Exception{
        String root=token(user(RoleName.SUPER_ADMIN));
        var peer=user(RoleName.PLATFORM_SUPER_ADMIN);
        assertEquals(200,status(patch("/api/v1/admin/users/"+peer.getId()+"/enabled").header("Authorization",root).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("enabled",false)))));
        assertEquals(204,status(delete("/api/v1/admin/users/"+peer.getId()).header("Authorization",root)));
        assertTrue(users.findById(peer.getId()).isEmpty());
    }

    @Test void platformSuperAdministratorCannotManageTheProtectedRoot()throws Exception{
        var platformSuper=user(RoleName.PLATFORM_SUPER_ADMIN);platformSuper.setPasswordHash(encoder.encode("Actor-Password-Verified-1"));users.saveAndFlush(platformSuper);String auth=token(platformSuper);
        var owner=user(RoleName.SUPER_ADMIN);
        assertTrue(status(patch("/api/v1/admin/users/"+owner.getId()+"/enabled").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("enabled",false))))>=400);
        assertTrue(status(patch("/api/v1/admin/users/"+owner.getId()+"/enabled").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("enabled",true))))>=400);
        assertTrue(status(delete("/api/v1/admin/users/"+owner.getId()).header("Authorization",auth))>=400);
        var assign=new HashMap<String,Object>();assign.put("profileId",null);
        assertTrue(status(put("/api/v1/admin/access/users/"+owner.getId()+"/profile").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(assign)))>=400);
        long versionBefore=users.findById(owner.getId()).orElseThrow().getTokenVersion();
        assertEquals(403,status(post("/api/v1/admin/access/reset").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("userId",owner.getId(),"action","REVOKE_SESSIONS","confirmation",owner.getEmail(),"password","Actor-Password-Verified-1")))));
        var reloaded=users.findById(owner.getId()).orElseThrow();
        assertTrue(reloaded.isEnabled());assertEquals(versionBefore,reloaded.getTokenVersion());
    }
}
