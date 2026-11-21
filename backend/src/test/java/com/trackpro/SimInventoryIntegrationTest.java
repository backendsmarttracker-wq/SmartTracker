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
class SimInventoryIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder; @Autowired DeviceRepository devices;
    record Actor(String token,UserEntity user) {}
    Actor actor() {
        String id=UUID.randomUUID().toString();var account=new OrganisationEntity();account.setName("SIMs "+id);account.setSlug("sims-"+id);account.setAdminEmail(id+"@example.test");account.setStatus("Active");account.setVehicleLimit(50);account=organisations.saveAndFlush(account);
        var user=new UserEntity();user.setEmail(id+"@example.test");user.setDisplayName("Admin");user.setPasswordHash(encoder.encode(id));user.setEnabled(true);user.setOrganisation(account);user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow())));user=users.saveAndFlush(user);
        return new Actor("Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now()),user);
    }
    DeviceEntity device(Actor actor,String number,String carrier){var device=new DeviceEntity();device.setOrganisation(actor.user().getOrganisation());device.setOwner(actor.user());device.setName("Linked vehicle");device.setImei("79"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10_000_000_000_000L)));device.setSimNumber(number);device.setMobileCarrier(carrier);device.setSimIccid("1234567890123456789");return devices.saveAndFlush(device);}
    @Test void duplicateAndInvalidCarrierWarningsAreScopedAndDoNotChangeData() throws Exception {
        var actor=actor();var foreign=actor();var first=device(actor,"08140647873","review@example.test");device(actor,"08140 647873","MTN");device(foreign,"08140647873","MTN");
        var response=http.perform(get("/api/v1/operations/sims/inventory").header("Authorization",actor.token())).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());var rows=mapper.readTree(response.getContentAsString());assertEquals(2,rows.size());for(var row:rows)assertTrue(row.path("duplicate").asBoolean());assertEquals("review@example.test",devices.findById(first.getId()).orElseThrow().getMobileCarrier());assertTrue(java.util.stream.StreamSupport.stream(rows.spliterator(),false).anyMatch(row->row.path("invalidCarrier").asBoolean()));
        var summary=http.perform(get("/api/v1/operations/sims/inventory/summary").header("Authorization",actor.token())).andReturn().getResponse();assertEquals(200,summary.getStatus(),summary.getContentAsString());var counts=mapper.readTree(summary.getContentAsString());assertEquals(2,counts.path("total").asInt());assertEquals(2,counts.path("duplicates").asInt());assertEquals(1,counts.path("carrier").asInt());assertEquals(0,counts.path("expired").asInt());
        assertEquals(403,http.perform(get("/api/v1/operations/sims/inventory/summary").header("Authorization",actor.token()).param("organisationId",foreign.user().getOrganisation().getId().toString())).andReturn().getResponse().getStatus());
        assertEquals(404,http.perform(put("/api/v1/operations/sims/inventory/device/"+first.getId()).header("Authorization",foreign.token()).contentType(MediaType.APPLICATION_JSON).content("{\"number\":\"08031234567\",\"carrier\":\"MTN\"}")).andReturn().getResponse().getStatus());
    }
    @Test void editUnlinkAndDeletePreserveVehicleAndIccid() throws Exception {
        var actor=actor();var device=device(actor,"08031234567","MTN");String base="/api/v1/operations/sims/inventory";
        assertEquals(200,http.perform(put(base+"/device/"+device.getId()).header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content("{\"number\":\"08039999999\",\"carrier\":\"Airtel\",\"iccid\":\"1234567890123456789\"}")).andReturn().getResponse().getStatus());
        assertEquals(200,http.perform(post(base+"/device/"+device.getId()+"/unlink").header("Authorization",actor.token())).andReturn().getResponse().getStatus());assertNull(devices.findById(device.getId()).orElseThrow().getSimNumber());assertNotNull(devices.findById(device.getId()).orElseThrow());
        var response=http.perform(get(base).header("Authorization",actor.token())).andReturn().getResponse();var rows=mapper.readTree(response.getContentAsString());assertEquals(1,rows.size());var row=rows.get(0);assertEquals("record",row.path("source").asText());assertEquals("1234567890123456789",row.path("iccid").asText());assertTrue(row.path("deviceId").isNull());
        assertEquals(204,http.perform(delete(base+"/record/"+row.path("sourceId").asText()).header("Authorization",actor.token())).andReturn().getResponse().getStatus());
        response=http.perform(post(base).header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content("{\"number\":\"08035555555\",\"carrier\":\"MTN\"}")).andReturn().getResponse();assertEquals(201,response.getStatus(),response.getContentAsString());
        assertEquals(400,http.perform(post(base).header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content("{\"number\":\"invalid\",\"carrier\":\"MTN\"}")).andReturn().getResponse().getStatus());
    }
}
