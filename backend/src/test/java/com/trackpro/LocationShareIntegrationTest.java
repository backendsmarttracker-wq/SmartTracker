package com.trackpro;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.licensing.DeviceLicenceGate;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("test")
class LocationShareIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @org.springframework.test.context.bean.override.mockito.MockitoBean DeviceLicenceGate gate;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder;
    @Autowired DeviceRepository devices; @Autowired TelemetryEventRepository telemetry; @Autowired LocationShareRepository shares;
    record Actor(String token, DeviceEntity device) {}
    Actor actor() {
        String id=UUID.randomUUID().toString(); var account=new OrganisationEntity(); account.setName("Links "+id); account.setSlug("links-"+id); account.setAdminEmail(id+"@example.test"); account.setStatus("Active"); account.setVehicleLimit(50); account=organisations.saveAndFlush(account);
        var user=new UserEntity(); user.setEmail(id+"@example.test"); user.setDisplayName("Admin"); user.setPasswordHash(encoder.encode(id)); user.setEnabled(true); user.setOrganisation(account); user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow()))); user=users.saveAndFlush(user);
        var device=new DeviceEntity(); device.setOrganisation(account); device.setOwner(user); device.setName("Private name"); device.setImei("77"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10_000_000_000_000L))); device=devices.saveAndFlush(device);
        return new Actor("Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now()),device);
    }
    @BeforeEach void licence() { when(gate.permits(any(),eq("control"))).thenReturn(true); }
    @Test void publicReadIsMinimalRevocableAndTenantScoped() throws Exception {
        var actor=actor(); var other=actor(); var fix=new TelemetryEvent(); fix.setDevice(actor.device()); fix.setLatitude(-1.29); fix.setLongitude(36.82); fix.setEventTime(Instant.now()); fix.setSpeedKph(50.0); telemetry.saveAndFlush(fix);
        var response=http.perform(post("/api/v1/location-shares").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("deviceId",actor.device().getId(),"expiresAt",Instant.now().plusSeconds(3600))))).andReturn().getResponse(); assertEquals(201,response.getStatus(),response.getContentAsString());
        var share=mapper.readTree(response.getContentAsString()); String token=share.path("token").asText(),id=share.path("id").asText(); assertEquals(43,token.length());
        response=http.perform(get("/api/v1/public/location-shares/"+token)).andReturn().getResponse(); assertEquals(200,response.getStatus(),response.getContentAsString());
        var position=mapper.readTree(response.getContentAsString()); assertEquals(-1.29,position.path("latitude").asDouble()); assertFalse(position.has("deviceId")); assertTrue(position.path("vehicleName").isNull()); assertTrue(position.path("speedKph").isNull()); assertEquals("ACTIVE",position.path("state").asText()); assertFalse(response.getContentAsString().contains("Private name")); assertEquals("no-store",response.getHeader("Cache-Control"));
        response=http.perform(get("/api/v1/location-shares/vehicle/"+actor.device().getId()).header("Authorization",actor.token())).andReturn().getResponse(); assertEquals(200,response.getStatus()); assertTrue(mapper.readTree(response.getContentAsString()).get(0).path("token").isNull());
        assertEquals(404,http.perform(delete("/api/v1/location-shares/"+id).header("Authorization",other.token())).andReturn().getResponse().getStatus());
        assertEquals(404,http.perform(get("/api/v1/location-shares/vehicle/"+actor.device().getId()).header("Authorization",other.token())).andReturn().getResponse().getStatus());
        assertEquals(204,http.perform(delete("/api/v1/location-shares/"+id).header("Authorization",actor.token())).andReturn().getResponse().getStatus());
        assertEquals(404,http.perform(get("/api/v1/public/location-shares/"+token)).andReturn().getResponse().getStatus());
        verify(abuse,atLeastOnce()).locationShare(eq(TokenHasher.sha256Hex(token)),anyString());
    }
    @Test void optionsControlDetailsScheduleAndSnapshot() throws Exception {
        var actor=actor(); var fix=new TelemetryEvent(); fix.setDevice(actor.device()); fix.setLatitude(-1.3); fix.setLongitude(36.8); fix.setEventTime(Instant.now()); fix.setSpeedKph(42.0); telemetry.saveAndFlush(fix);
        var body=new java.util.HashMap<String,Object>(Map.of("deviceId",actor.device().getId(),"expiresAt",Instant.now().plusSeconds(7200),"shareType","LIVE","showName",true,"showSpeed",true,"label","Delivery"));
        var response=http.perform(post("/api/v1/location-shares").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse(); assertEquals(201,response.getStatus(),response.getContentAsString());
        var position=mapper.readTree(http.perform(get("/api/v1/public/location-shares/"+mapper.readTree(response.getContentAsString()).path("token").asText())).andReturn().getResponse().getContentAsString());
        assertEquals("Private name",position.path("vehicleName").asText()); assertEquals(42.0,position.path("speedKph").asDouble()); assertTrue(position.path("moving").asBoolean()); assertTrue(position.path("plate").isNull()); assertEquals("Delivery",position.path("label").asText());
        body.put("startsAt",Instant.now().plusSeconds(3600));
        response=http.perform(post("/api/v1/location-shares").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse(); assertEquals(201,response.getStatus(),response.getContentAsString());
        position=mapper.readTree(http.perform(get("/api/v1/public/location-shares/"+mapper.readTree(response.getContentAsString()).path("token").asText())).andReturn().getResponse().getContentAsString());
        assertEquals("SCHEDULED",position.path("state").asText()); assertTrue(position.path("latitude").isNull());
        body.put("shareType","SNAPSHOT");
        assertEquals(400,http.perform(post("/api/v1/location-shares").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse().getStatus(),"a snapshot cannot start later");
        body.remove("startsAt");
        response=http.perform(post("/api/v1/location-shares").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andReturn().getResponse(); assertEquals(201,response.getStatus());
        String snapshot=mapper.readTree(response.getContentAsString()).path("token").asText();
        var later=new TelemetryEvent(); later.setDevice(actor.device()); later.setLatitude(-1.5); later.setLongitude(37.0); later.setEventTime(Instant.now().plusSeconds(5)); telemetry.saveAndFlush(later);
        position=mapper.readTree(http.perform(get("/api/v1/public/location-shares/"+snapshot)).andReturn().getResponse().getContentAsString());
        assertEquals(-1.3,position.path("latitude").asDouble(),"a snapshot keeps the position from when it was shared"); assertEquals("SNAPSHOT",position.path("shareType").asText());
    }
    @Test void rejectsExpiredLinksAndRateLimitsPublicReads() throws Exception {
        var actor=actor();
        for(Instant expiry:List.of(Instant.now().minusSeconds(1),Instant.now().plus(Duration.ofDays(31)))) assertEquals(400,http.perform(post("/api/v1/location-shares").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("deviceId",actor.device().getId(),"expiresAt",expiry)))).andReturn().getResponse().getStatus());
        String token="a".repeat(43); var share=new LocationShareEntity(); share.deviceId=actor.device().getId(); share.organisationId=actor.device().getOrganisation().getId(); share.createdBy=actor.device().getOwner().getId(); share.tokenHash=TokenHasher.sha256Hex(token); share.expiresAt=Instant.now().minusSeconds(1); shares.saveAndFlush(share);
        assertEquals(404,http.perform(get("/api/v1/public/location-shares/"+token)).andReturn().getResponse().getStatus());
        doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"Retry later")).when(abuse).locationShare(anyString(),anyString());
        var response=http.perform(get("/api/v1/public/location-shares/"+token)).andReturn().getResponse(); assertEquals(429,response.getStatus()); assertEquals("60",response.getHeader("Retry-After"));
    }
}
