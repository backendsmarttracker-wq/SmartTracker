package com.trackpro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.model.RoleName;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.repository.RoleRepository;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.JwtService;
import com.trackpro.security.TrackProUserPrincipal;
import com.trackpro.service.DefaultTenant;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Secondary links share visibility only; primary links move ownership and use the destination account's seat. */
@SpringBootTest
@AutoConfigureMockMvc(print=org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class DeviceAccountLinkIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.trackpro.security.AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired JdbcTemplate jdbc; @Autowired JwtService jwt;
    @Autowired OrganisationRepository accounts; @Autowired UserRepository users; @Autowired RoleRepository roles; @Autowired DeviceRepository devices;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;

    OrganisationEntity account(){var row=new OrganisationEntity();row.setName("Link client "+UUID.randomUUID().toString().substring(0,6));row.setSlug("link-"+UUID.randomUUID());row.setAdminEmail("contact@example.test");row.setVehicleLimit(20);return accounts.saveAndFlush(row);}
    UserEntity user(RoleName role,OrganisationEntity account){var row=new UserEntity();row.setEmail("link-"+UUID.randomUUID()+"@example.test");row.setDisplayName("Link user");row.setPasswordHash(encoder.encode(UUID.randomUUID().toString()));row.setOrganisation(account);row.setRoles(new LinkedHashSet<>(List.of(roles.findByName(role).orElseThrow())));return users.saveAndFlush(row);}
    String token(UserEntity user){return "Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,user.getRoles().stream().map(role->role.getName().name()).toList()),Instant.now());}
    static String imei(){return "36"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L));}
    JsonNode read(org.springframework.test.web.servlet.ResultActions result)throws Exception{return mapper.readTree(result.andReturn().getResponse().getContentAsString());}

    UUID register(String auth,Map<String,Object> extra)throws Exception{
        var body=new LinkedHashMap<String,Object>(Map.of("imei",imei(),"name","Linked vehicle","licencePackId",RegistrationLicenceFixture.issue(jdbc,DefaultTenant.ID,1)));body.putAll(extra);
        return UUID.fromString(read(http.perform(post("/api/v1/devices").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andExpect(status().isOk())).get("id").asText());
    }
    org.springframework.test.web.servlet.ResultActions link(String auth,UUID device,UUID account,String mode)throws Exception{
        return http.perform(post("/api/v1/devices/"+device+"/account-links").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("organisationId",account,"mode",mode))));
    }

    @Test void secondaryLinkSharesVisibilityButNotOwnershipOrSeat()throws Exception{
        String root=token(user(RoleName.SUPER_ADMIN,null));var client=account();String clientAuth=token(user(RoleName.TENANT_ADMIN,client));
        UUID device=register(root,Map.of());
        assertEquals(DefaultTenant.ID,devices.findById(device).orElseThrow().getOrganisation().getId(),"no account chosen: the platform account owns it");
        http.perform(get("/api/v1/devices/"+device).header("Authorization",clientAuth)).andExpect(status().isNotFound());

        var overview=read(link(root,device,client.getId(),"SECONDARY").andExpect(status().isOk()));
        assertEquals(client.getId().toString(),overview.get("secondary").get(0).get("organisationId").asText());
        http.perform(get("/api/v1/devices/"+device).header("Authorization",clientAuth)).andExpect(status().isOk());
        assertEquals(DefaultTenant.ID,devices.findById(device).orElseThrow().getOrganisation().getId(),"the owner keeps the vehicle");
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id=? AND p.organisation_id=?",Integer.class,device,DefaultTenant.ID),"the owner keeps paying the seat");
        http.perform(put("/api/v1/devices/"+device).header("Authorization",clientAuth).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Renamed by viewer account\"}"))
            .andExpect(result->assertTrue(result.getResponse().getStatus()==403||result.getResponse().getStatus()==404,"a secondary account cannot change the vehicle"));
        link(clientAuth,device,client.getId(),"SECONDARY").andExpect(result->assertTrue(result.getResponse().getStatus()>=400,"a secondary account cannot manage links"));

        http.perform(delete("/api/v1/devices/"+device+"/account-links/"+client.getId()).header("Authorization",root)).andExpect(status().isOk());
        http.perform(get("/api/v1/devices/"+device).header("Authorization",clientAuth)).andExpect(status().isNotFound());

        link(root,device,client.getId(),"SECONDARY").andExpect(status().isOk());
        http.perform(delete("/api/v1/devices/"+device).header("Authorization",root)).andExpect(result->assertTrue(result.getResponse().getStatus()<300,"archive"));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM device_account_links WHERE device_id=?",Integer.class,device),"archiving clears secondary links");
    }

    @Test void primaryLinkNeedsAFreeSeatAndMovesOwnershipWithIt()throws Exception{
        String root=token(user(RoleName.SUPER_ADMIN,null));var client=account();
        UUID device=register(root,Map.of());
        link(root,device,client.getId(),"SECONDARY").andExpect(status().isOk());
        link(root,device,client.getId(),"PRIMARY").andExpect(status().isBadRequest());
        assertEquals(DefaultTenant.ID,devices.findById(device).orElseThrow().getOrganisation().getId(),"a refused move changes nothing");

        UUID clientPack=RegistrationLicenceFixture.issue(jdbc,client.getId(),1);
        var overview=read(link(root,device,client.getId(),"PRIMARY").andExpect(status().isOk()));
        assertEquals(client.getId().toString(),overview.get("ownerId").asText());
        assertEquals(0,overview.get("secondary").size(),"the new owner is no longer a secondary link");
        assertEquals(clientPack,jdbc.queryForObject("SELECT pack_id FROM licence_slots WHERE device_id=?",UUID.class,device),"the destination account's seat is used");
    }

    @Test void registrationForAnAccountWithoutSeatsLinksItAsSecondary()throws Exception{
        String root=token(user(RoleName.SUPER_ADMIN,null));var client=account();String clientAuth=token(user(RoleName.VIEWER,client));
        UUID device=register(root,Map.of("secondaryAccountId",client.getId()));
        assertEquals(DefaultTenant.ID,devices.findById(device).orElseThrow().getOrganisation().getId());
        http.perform(get("/api/v1/devices/"+device).header("Authorization",clientAuth)).andExpect(status().isOk());
        var page=read(http.perform(get("/api/v1/devices").param("size","50").header("Authorization",clientAuth)).andExpect(status().isOk()));
        boolean listed=false;for(var row:page.get("content"))listed|=device.toString().equals(row.get("id").asText());
        assertTrue(listed,"the linked account lists the vehicle");
    }
}
