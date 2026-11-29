package com.trackpro;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.RoleName;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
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

/** Removing a device archives it: history survives, live scope forgets it, and the IMEI is reusable. */
@SpringBootTest
@AutoConfigureMockMvc(print=org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class DeviceArchiveIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.trackpro.security.AuthAbuseGuard abuse;
    @Autowired com.trackpro.repository.UserRepository users;
    @Autowired com.trackpro.repository.RoleRepository roles;
    @Autowired com.trackpro.repository.DeviceRepository devices;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired jakarta.persistence.EntityManager entities;

    String token()throws Exception{
        String password=UUID.randomUUID().toString();
        var user=new com.trackpro.model.UserEntity();user.setEmail("archive-"+UUID.randomUUID()+"@example.test");user.setDisplayName("Archive test");
        user.setPasswordHash(encoder.encode(password));user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.SUPER_ADMIN).orElseThrow())));users.saveAndFlush(user);
        var login=mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("email",user.getEmail(),"password",password)))).andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(login.getResponse().getContentAsString()).get("accessToken").asText();
    }
    UUID create(String auth,String imei)throws Exception{
        var pack=RegistrationLicenceFixture.issue(jdbc,com.trackpro.service.DefaultTenant.ID,1);
        var created=mvc.perform(post("/api/v1/devices").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("imei",imei,"name","Archive vehicle","licencePackId",pack)))).andExpect(status().isOk()).andReturn();
        return UUID.fromString(json.readTree(created.getResponse().getContentAsString()).get("id").asText());
    }
    UUID telemetry(UUID device){
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO telemetry_events(id,device_id,event_time,received_at,alert_status,alert_attempts,latitude,longitude) VALUES(?,?,?,?,'SKIPPED',0,-1.28,36.82)",id,device,java.sql.Timestamp.from(Instant.now()),java.sql.Timestamp.from(Instant.now()));
        return id;
    }
    long liveCount(String auth)throws Exception{
        return json.readTree(mvc.perform(get("/api/v1/devices").param("size","100").header("Authorization",auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("totalElements").asLong();
    }

    @Test void userRemovalArchivesKeepsHistoryLeavesLiveScopeAndFreesTheImei()throws Exception{
        String auth=token();String imei="35"+String.format("%013d",Math.abs(new Random().nextLong())%10000000000000L);
        UUID device=create(auth,imei);UUID event=telemetry(device);long before=liveCount(auth);
        mvc.perform(delete("/api/v1/devices/"+device).header("Authorization",auth)).andExpect(status().is2xxSuccessful());

        assertNotNull(jdbc.queryForObject("SELECT archived_at FROM devices WHERE id=?",Object.class,device),"row is archived, not deleted");
        assertNotNull(jdbc.queryForObject("SELECT archived_by FROM devices WHERE id=?",UUID.class,device));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM telemetry_events WHERE id=?",Integer.class,event),"history survives");
        assertEquals(before-1,liveCount(auth));
        mvc.perform(get("/api/v1/devices/"+device).header("Authorization",auth)).andExpect(status().isNotFound());
        assertTrue(devices.findByImei(imei).isEmpty(),"ingestion no longer resolves the archived IMEI");
        assertFalse(devices.existsByImei(imei));
        // Archiving twice is not an error path for callers: the device is simply no longer found.
        mvc.perform(delete("/api/v1/devices/"+device).header("Authorization",auth)).andExpect(status().isNotFound());

        UUID replacement=create(auth,imei);assertNotEquals(device,replacement);
        assertEquals(replacement,devices.findByImei(imei).orElseThrow().getId());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM devices WHERE imei=?",Integer.class,imei));
        // Historical rows still resolve their archived device for authorised history readers.
        String archivedName=tx.execute(status->entities.find(com.trackpro.model.TelemetryEvent.class,event).getDevice().getName());
        assertEquals("Archive vehicle",archivedName);
    }
    @Test void adminRemovalArchivesWith204AndReleasesTheLicence()throws Exception{
        String auth=token();String imei="36"+String.format("%013d",Math.abs(new Random().nextLong())%10000000000000L);
        UUID device=create(auth,imei);
        mvc.perform(delete("/api/v1/admin/devices/"+device).header("Authorization",auth)).andExpect(status().isNoContent());
        assertNotNull(jdbc.queryForObject("SELECT archived_at FROM devices WHERE id=?",Object.class,device));
        assertEquals("Archived",jdbc.queryForObject("SELECT status FROM devices WHERE id=?",String.class,device));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM licence_slots WHERE device_id=?",Integer.class,device));
        mvc.perform(get("/api/v1/admin/devices/"+device).header("Authorization",auth)).andExpect(status().isNotFound());
    }
    @Test void vehicleWithAttachedAccessoriesMustBeClearedFirst()throws Exception{
        String auth=token();
        UUID vehicle=create(auth,"37"+String.format("%013d",Math.abs(new Random().nextLong())%10000000000000L));
        UUID camera=create(auth,"38"+String.format("%013d",Math.abs(new Random().nextLong())%10000000000000L));
        jdbc.update("UPDATE devices SET gateway_device_id=? WHERE id=?",vehicle,camera);
        mvc.perform(delete("/api/v1/admin/devices/"+vehicle).header("Authorization",auth)).andExpect(status().isBadRequest());
        assertNull(jdbc.queryForObject("SELECT archived_at FROM devices WHERE id=?",Object.class,vehicle));
        mvc.perform(delete("/api/v1/admin/devices/"+camera).header("Authorization",auth)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/admin/devices/"+vehicle).header("Authorization",auth)).andExpect(status().isNoContent());
    }
}
