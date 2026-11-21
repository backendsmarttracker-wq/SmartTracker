package com.trackpro;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class FleetDirectoryIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder; @Autowired DeviceRepository devices; @Autowired JdbcTemplate jdbc;
    record Actor(String token,UserEntity user) {}
    Actor actor() {
        String id=UUID.randomUUID().toString();var account=new OrganisationEntity();account.setName("Register "+id);account.setSlug("register-"+id);account.setAdminEmail(id+"@example.test");account.setStatus("Active");account.setVehicleLimit(50);account=organisations.saveAndFlush(account);
        var user=new UserEntity();user.setEmail(id+"@example.test");user.setDisplayName("Admin");user.setPasswordHash(encoder.encode(id));user.setEnabled(true);user.setOrganisation(account);user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow())));user=users.saveAndFlush(user);
        return new Actor("Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now()),user);
    }
    DeviceEntity device(Actor actor,boolean sim){var device=new DeviceEntity();device.setOrganisation(actor.user().getOrganisation());device.setOwner(actor.user());device.setName("Delivery");device.setDeviceType("GPS Tracker");device.setImei("71"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10_000_000_000_000L)));device.setSimNumber(sim?"08031234567":null);device.setMobileCarrier("MTN");return devices.saveAndFlush(device);}
    void report(Actor actor,DeviceEntity device,double speed){
        jdbc.execute("CREATE TABLE IF NOT EXISTS device_latest_state(device_id UUID PRIMARY KEY,event_id UUID,event_time TIMESTAMP,received_at TIMESTAMP,latitude DOUBLE,longitude DOUBLE,speed_kph DOUBLE,heading_deg DOUBLE,satellites INT,ignition BOOLEAN,voltage_mv INT,gps_fix BOOLEAN)");
        var pack=UUID.randomUUID();var now=Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,revoked,created_by,created_at) VALUES(?,?,'ADVANCED_AI',86400,false,?,?)",pack,actor.user().getOrganisation().getId(),actor.user().getId(),now);
        jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,device_id,remaining_seconds,expires_at,assigned_at) VALUES(?,?,?,?,86400,?,?)",UUID.randomUUID(),pack,pack,device.getId(),Timestamp.from(Instant.now().plusSeconds(86400)),now);
        jdbc.update("INSERT INTO device_latest_state(device_id,event_id,event_time,received_at,speed_kph,ignition) VALUES(?,?,?,?,?,true)",device.getId(),UUID.randomUUID(),now,now,speed);
    }
    @Test void cardsAndDatabaseFiltersCoverWholeFleetAndRejectForeignScope() throws Exception {
        var actor=actor();var other=actor();var moving=device(actor,true);var idle=device(actor,false);device(other,true);report(actor,moving,30);report(actor,idle,0);
        var response=http.perform(get("/api/v1/devices/filter").header("Authorization",actor.token()).param("kind","vehicles").param("status","moving").param("size","1")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());var data=mapper.readTree(response.getContentAsString());assertEquals(1,data.path("totalElements").asInt());assertEquals("moving",data.path("content").get(0).path("status").asText());
        response=http.perform(get("/api/v1/devices/summary").header("Authorization",actor.token()).param("kind","vehicles")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());data=mapper.readTree(response.getContentAsString());assertEquals(2,data.path("total").asInt());assertEquals(1,data.path("moving").asInt());assertEquals(1,data.path("idle").asInt());
        response=http.perform(get("/api/v1/devices/filter").header("Authorization",actor.token()).param("hasSim","false").param("carrier","MTN").param("deviceType","GPS Tracker")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());assertEquals(1,mapper.readTree(response.getContentAsString()).path("totalElements").asInt());
        assertEquals(403,http.perform(get("/api/v1/devices/filter").header("Authorization",actor.token()).param("organisationId",other.user().getOrganisation().getId().toString())).andReturn().getResponse().getStatus());
    }
    @Test void bulkArchiveIsAtomicAndAccountAssignmentRequiresManagedDestination() throws Exception {
        var actor=actor();var other=actor();var own=device(actor,true);var foreign=device(other,true);
        var response=http.perform(post("/api/v1/devices/bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId(),foreign.getId()),"action","archive")))).andReturn().getResponse();assertEquals(404,response.getStatus(),response.getContentAsString());assertNull(devices.findById(own.getId()).orElseThrow().getArchivedAt());
        response=http.perform(post("/api/v1/devices/bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId()),"action","assign","organisationId",other.user().getOrganisation().getId())))).andReturn().getResponse();assertEquals(403,response.getStatus(),response.getContentAsString());
        response=http.perform(post("/api/v1/devices/bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId()),"action","archive")))).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());assertNotNull(jdbc.queryForObject("SELECT archived_at FROM devices WHERE id=?",Timestamp.class,own.getId()));
    }
}
