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

/** Replacing a vehicle's tracker keeps the vehicle and its history; ledger lists search on the server. */
@SpringBootTest
@AutoConfigureMockMvc(print=org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@ActiveProfiles("test")
class TrackerReplacementIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.trackpro.security.AuthAbuseGuard abuse;
    @Autowired com.trackpro.repository.UserRepository users;
    @Autowired com.trackpro.repository.RoleRepository roles;
    @Autowired com.trackpro.repository.DeviceRepository devices;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    String token()throws Exception{
        String password=UUID.randomUUID().toString();
        var user=new com.trackpro.model.UserEntity();user.setEmail("replace-"+UUID.randomUUID()+"@example.test");user.setDisplayName("Replace test");
        user.setPasswordHash(encoder.encode(password));user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.SUPER_ADMIN).orElseThrow())));users.saveAndFlush(user);
        var login=mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("email",user.getEmail(),"password",password)))).andExpect(status().isOk()).andReturn();
        return "Bearer "+json.readTree(login.getResponse().getContentAsString()).get("accessToken").asText();
    }
    static String imei(){return "35"+String.format("%013d",Math.abs(new Random().nextLong())%10000000000000L);}
    UUID create(String auth,String imei)throws Exception{
        var pack=RegistrationLicenceFixture.issue(jdbc,com.trackpro.service.DefaultTenant.ID,1);
        var created=mvc.perform(post("/api/v1/devices").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("imei",imei,"name","Replace vehicle","licencePackId",pack)))).andExpect(status().isOk()).andReturn();
        return UUID.fromString(json.readTree(created.getResponse().getContentAsString()).get("id").asText());
    }
    org.springframework.test.web.servlet.ResultActions replace(String auth,UUID device,String imei)throws Exception{
        return mvc.perform(post("/api/v1/devices/"+device+"/replace-tracker").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content("{\"imei\":\""+imei+"\"}"));
    }

    @Test void newTrackerTakesOverTheSameVehicleAndHistory()throws Exception{
        String auth=token(),oldImei=imei(),newImei=imei();UUID device=create(auth,oldImei);
        UUID event=UUID.randomUUID();
        jdbc.update("INSERT INTO telemetry_events(id,device_id,event_time,received_at,alert_status,alert_attempts,latitude,longitude) VALUES(?,?,?,?,'SKIPPED',0,-1.28,36.82)",event,device,java.sql.Timestamp.from(Instant.now()),java.sql.Timestamp.from(Instant.now()));

        replace(auth,device,newImei).andExpect(status().isOk());

        assertEquals(device,devices.findByImei(newImei).orElseThrow().getId(),"the new tracker reports into the same vehicle");
        assertTrue(devices.findByImei(oldImei).isEmpty(),"the old tracker no longer resolves");
        assertEquals(device,jdbc.queryForObject("SELECT device_id FROM telemetry_events WHERE id=?",UUID.class,event),"history stays with the vehicle");
        UUID other=create(auth,oldImei);assertNotEquals(device,other,"the old tracker can be fitted to another vehicle");
    }

    @Test void refusesInvalidDuplicateOrUnchangedImei()throws Exception{
        String auth=token(),first=imei(),second=imei();UUID device=create(auth,first);create(auth,second);
        replace(auth,device,"12ab").andExpect(status().isBadRequest());
        replace(auth,device,first).andExpect(status().isBadRequest());
        replace(auth,device,second).andExpect(status().isBadRequest());
        assertEquals(first,devices.findById(device).orElseThrow().getImei());
    }

    @Test void ledgerListsSearchOnTheServer()throws Exception{
        String auth=token(),marker="zq"+UUID.randomUUID().toString().substring(0,8);
        mvc.perform(post("/api/v1/vendors").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Vendor "+marker+"\"}")).andExpect(status().is2xxSuccessful());
        mvc.perform(post("/api/v1/vendors").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Unrelated vendor\"}")).andExpect(status().is2xxSuccessful());
        var page=json.readTree(mvc.perform(get("/api/v1/vendors").param("search",marker.toUpperCase()).header("Authorization",auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1,page.get("totalElements").asInt());
        var none=json.readTree(mvc.perform(get("/api/v1/vendors").param("search","100%_none").header("Authorization",auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(0,none.get("totalElements").asInt(),"wildcards in the search text are literal");
    }
}
