package com.trackpro;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import com.trackpro.alert.*;
import java.time.*;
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
class AlertFeedIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http; @Autowired ObjectMapper mapper; @Autowired UserRepository users; @Autowired RoleRepository roles;
    @Autowired OrganisationRepository organisations; @Autowired JwtService jwt; @Autowired PasswordEncoder encoder;
    @Autowired DeviceRepository devices; @Autowired DeviceAlertRepository alerts;
    record Actor(String token, DeviceEntity device) {}
    Actor actor() {
        String id=UUID.randomUUID().toString();var account=new OrganisationEntity();account.setName("Alerts "+id);account.setSlug("alerts-"+id);account.setAdminEmail(id+"@example.test");account.setStatus("Active");account.setVehicleLimit(50);account=organisations.saveAndFlush(account);
        var user=new UserEntity();user.setEmail(id+"@example.test");user.setDisplayName("Admin");user.setPasswordHash(encoder.encode(id));user.setEnabled(true);user.setOrganisation(account);user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.TENANT_ADMIN).orElseThrow())));user=users.saveAndFlush(user);
        var device=new DeviceEntity();device.setOrganisation(account);device.setOwner(user);device.setName("Delivery");device.setImei("78"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10_000_000_000_000L)));device=devices.saveAndFlush(device);
        return new Actor("Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now()),device);
    }
    DeviceAlert alert(Actor actor, AlertType type, AlertSeverity severity, Instant time) { var alert=new DeviceAlert();alert.setDevice(actor.device());alert.setAlertType(type);alert.setSeverity(severity);alert.setAlertTime(time);alert.setMessage("Test event");return alerts.saveAndFlush(alert); }
    @Test void pagingFiltersSummaryAndExportCoverTheWholeScopedSet() throws Exception {
        var actor=actor();var other=actor();var now=Instant.now();
        alert(actor,AlertType.GEOFENCE_ENTER,AlertSeverity.HIGH,now);alert(actor,AlertType.GEOFENCE_EXIT,AlertSeverity.LOW,now.minusSeconds(3600));alert(actor,AlertType.GEOFENCE_ENTER,AlertSeverity.HIGH,now.minus(Duration.ofDays(3)));alert(other,AlertType.GEOFENCE_ENTER,AlertSeverity.HIGH,now);
        var response=http.perform(get("/api/v1/telemetry/alerts/page").header("Authorization",actor.token()).param("size","1")).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());var page=mapper.readTree(response.getContentAsString());assertEquals(3,page.path("totalElements").asInt());assertEquals(1,page.path("content").size());
        response=http.perform(get("/api/v1/telemetry/alerts/page").header("Authorization",actor.token()).param("type","GEOFENCE_ENTER").param("severity","HIGH").param("from",now.minusSeconds(86400).toString())).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());assertEquals(1,mapper.readTree(response.getContentAsString()).path("totalElements").asInt());
        response=http.perform(get("/api/v1/telemetry/alerts/summary").header("Authorization",actor.token())).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());var summary=mapper.readTree(response.getContentAsString());assertEquals(3,summary.path("total").asInt());assertEquals(2,summary.path("critical").asInt());assertEquals(3,summary.path("unacknowledged").asInt());
        var result=http.perform(get("/api/v1/telemetry/alerts/export").header("Authorization",actor.token()).param("type","GEOFENCE_EXIT")).andReturn();
        if(result.getRequest().isAsyncStarted())result=http.perform(asyncDispatch(result)).andReturn();
        assertEquals(200,result.getResponse().getStatus());var csv=result.getResponse().getContentAsString();assertTrue(csv.contains("GEOFENCE_EXIT"));assertFalse(csv.contains("GEOFENCE_ENTER"));
        assertEquals(400,http.perform(get("/api/v1/telemetry/alerts/page").header("Authorization",actor.token()).param("size","1000")).andReturn().getResponse().getStatus());
    }
    @Test void bulkAcknowledgeRejectsForeignIdsAtomically() throws Exception {
        var actor=actor();var other=actor();var own=alert(actor,AlertType.GEOFENCE_ENTER,AlertSeverity.HIGH,Instant.now());var foreign=alert(other,AlertType.GEOFENCE_ENTER,AlertSeverity.HIGH,Instant.now());
        var response=http.perform(post("/api/v1/telemetry/alerts/acknowledge-bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId(),foreign.getId()))))).andReturn().getResponse();assertEquals(404,response.getStatus(),response.getContentAsString());assertFalse(alerts.findById(own.getId()).orElseThrow().isAcknowledged());
        response=http.perform(post("/api/v1/telemetry/alerts/acknowledge-bulk").header("Authorization",actor.token()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("ids",List.of(own.getId()))))).andReturn().getResponse();assertEquals(200,response.getStatus(),response.getContentAsString());assertTrue(alerts.findById(own.getId()).orElseThrow().isAcknowledged());
        response=http.perform(get("/api/v1/telemetry/alerts/page").header("Authorization",actor.token()).param("acknowledged","false")).andReturn().getResponse();assertEquals(0,mapper.readTree(response.getContentAsString()).path("totalElements").asInt());
    }
}
