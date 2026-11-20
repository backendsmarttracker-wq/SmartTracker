package com.trackpro;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.demo.*;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Demo accounts are view-only for every role, publish credentials only for a verified viewer, and stay bounded. */
@SpringBootTest @AutoConfigureMockMvc(print=MockMvcPrint.NONE) @ActiveProfiles("test")
class DemoAccountIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired MockMvc http;@Autowired ObjectMapper mapper;@Autowired UserRepository users;@Autowired RoleRepository roles;@Autowired JwtService jwt;
    @Autowired OrganisationRepository organisations;@Autowired DeviceRepository devices;@Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;@Autowired TransactionTemplate transaction;@Autowired DemoAccounts demoAccounts;

    OrganisationEntity account(boolean demo){var row=new OrganisationEntity();String id=UUID.randomUUID().toString();row.setName("Account "+id);row.setSlug("acct-"+id);row.setAdminEmail("owner-"+id+"@example.test");row.setStatus("Active");row.setDemo(demo);return organisations.saveAndFlush(row);}
    UserEntity user(RoleName role,OrganisationEntity account,String email,String password){var row=new UserEntity();row.setEmail(email);row.setDisplayName("Demo test");row.setPasswordHash(encoder.encode(password));row.setEnabled(true);row.setOrganisation(account);row.setRoles(new LinkedHashSet<>(List.of(roles.findByName(role).orElseThrow())));return users.saveAndFlush(row);}
    UserEntity user(RoleName role,OrganisationEntity account){return user(role,account,"demo-"+UUID.randomUUID()+"@example.test",UUID.randomUUID().toString());}
    String token(UserEntity user){return "Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,PlatformRoles.effective(user)),Instant.now());}
    org.springframework.mock.web.MockHttpServletResponse send(org.springframework.test.web.servlet.RequestBuilder request)throws Exception{return http.perform(request).andReturn().getResponse();}
    String rename()throws Exception{return mapper.writeValueAsString(Map.of("displayName","Renamed"));}

    @Test void everyWriteFromADemoAccountIsRefusedWhateverTheRole()throws Exception{
        var demo=account(true);
        for(var role:List.of(RoleName.VIEWER,RoleName.TENANT_ADMIN,RoleName.FLEET_MANAGER)){
            String auth=token(user(role,demo));
            assertEquals(200,send(get("/api/v1/users/me").header("Authorization",auth)).getStatus(),role.name());
            var renamed=send(put("/api/v1/users/me").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(rename()));
            assertEquals(403,renamed.getStatus(),role.name());
            assertTrue(renamed.getContentAsString().contains("Demo accounts are view-only"),renamed.getContentAsString());
            assertEquals(403,send(post("/api/v1/geofences").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content("{}")).getStatus(),role.name());
            assertEquals(403,send(delete("/api/v1/devices/"+UUID.randomUUID()).header("Authorization",auth)).getStatus(),role.name());
            assertEquals(403,send(patch("/api/v1/accounts/"+demo.getId()+"/users/"+UUID.randomUUID()).header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content("{}")).getStatus(),role.name());
        }
    }

    @Test void demoSessionsKeepReadLikeRequestsAndReportTheDemoFlag()throws Exception{
        var viewer=user(RoleName.VIEWER,account(true));String auth=token(viewer);
        var ticket=send(post("/api/v1/realtime/ticket").header("Authorization",auth));
        assertFalse(ticket.getContentAsString().contains("Demo accounts are view-only"),"realtime ticket must stay available");
        assertTrue(mapper.readTree(send(get("/api/v1/users/me").header("Authorization",auth)).getContentAsString()).path("demo").asBoolean());
        var regular=user(RoleName.VIEWER,account(false));
        assertFalse(mapper.readTree(send(get("/api/v1/users/me").header("Authorization",token(regular))).getContentAsString()).path("demo").asBoolean());
        assertEquals(200,send(put("/api/v1/users/me").header("Authorization",token(regular)).contentType(MediaType.APPLICATION_JSON).content(rename())).getStatus(),"non-demo users are unaffected");
    }

    @Test void publicCredentialsAreServedOnlyForAnEnabledViewerInsideAnOperationalDemoAccount()throws Exception{
        String password="Demo-Password-Long-Enough-1";
        var demo=account(true);var viewer=user(RoleName.VIEWER,demo,"viewer-"+UUID.randomUUID()+"@example.test",password);
        assertTrue(new DemoAccountController(jdbc,true,viewer.getEmail(),password).verified());
        assertFalse(new DemoAccountController(jdbc,false,viewer.getEmail(),password).verified(),"disabled by configuration");
        assertFalse(new DemoAccountController(jdbc,true,"",password).verified());
        var admin=user(RoleName.TENANT_ADMIN,demo);
        assertFalse(new DemoAccountController(jdbc,true,admin.getEmail(),password).verified(),"privileged roles are never published");
        var real=user(RoleName.VIEWER,account(false));
        assertFalse(new DemoAccountController(jdbc,true,real.getEmail(),password).verified(),"users outside demo accounts are never published");
        jdbc.update("UPDATE users SET enabled=false WHERE id=?",viewer.getId());
        assertFalse(new DemoAccountController(jdbc,true,viewer.getEmail(),password).verified(),"disabled users are never published");
        jdbc.update("UPDATE organisations SET status='Suspended' WHERE id=?",demo.getId());jdbc.update("UPDATE users SET enabled=true WHERE id=?",viewer.getId());
        assertFalse(new DemoAccountController(jdbc,true,viewer.getEmail(),password).verified(),"suspended demo accounts are never published");
        var body=mapper.readTree(send(get("/api/v1/auth/demo-account")).getContentAsString());
        assertFalse(body.path("available").asBoolean(),"the endpoint is public and off by default");
        assertFalse(body.has("password"));
    }

    @Test void demoAssistantCallsAreCappedPerDayWhileOtherAccountsAreNotCounted(){
        var budget=new DemoAiBudget(demoAccounts,2);
        var viewer=user(RoleName.VIEWER,account(true));
        budget.consume(viewer.getId());budget.consume(viewer.getId());
        var refused=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->budget.consume(viewer.getId()));
        assertEquals(429,refused.getStatusCode().value());
        var regular=user(RoleName.VIEWER,account(false));
        for(int i=0;i<5;i++)budget.consume(regular.getId());
    }

    @Test void provisionerBuildsAViewerDemoAccountIdempotentlyAndNeverAdoptsRealUsers(){
        String email="provisioned-"+UUID.randomUUID()+"@example.test";
        var provisioner=new DemoAccountProvisioner(organisations,users,roles,devices,encoder,transaction,email,"Provisioned-Demo-Password-1");
        provisioner.run(null);provisioner.run(null);
        var user=users.findByEmailIgnoreCase(email).orElseThrow();
        var account=organisations.findById(user.getOrganisation().getId()).orElseThrow();
        assertTrue(account.isDemo());
        assertEquals(Set.of("VIEWER"),jdbc.queryForList("SELECT r.name FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=?",String.class,user.getId()).stream().collect(java.util.stream.Collectors.toSet()));
        assertTrue(encoder.matches("Provisioned-Demo-Password-1",user.getPasswordHash()));
        assertEquals(5,jdbc.queryForObject("SELECT count(*) FROM devices WHERE organisation_id=?",Integer.class,account.getId()));
        var real=user(RoleName.TENANT_ADMIN,account(false));
        new DemoAccountProvisioner(organisations,users,roles,devices,encoder,transaction,real.getEmail(),"Provisioned-Demo-Password-1").run(null);
        assertEquals(Set.of("TENANT_ADMIN"),jdbc.queryForList("SELECT r.name FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=?",String.class,real.getId()).stream().collect(java.util.stream.Collectors.toSet()));
        assertEquals(Boolean.FALSE,jdbc.queryForObject("SELECT o.demo FROM users u JOIN organisations o ON o.id=u.organisation_id WHERE u.id=?",Boolean.class,real.getId()));
    }

    @Test void simulatedVehiclesDriveNairobiCorridorsThenParkWithTheIgnitionOff(){
        Instant start=Instant.parse("2026-11-20T08:00:00Z");
        boolean parked=false,moving=false;long odometer=-1;
        for(int step=0;step<720;step++){
            var frame=DemoFleetSimulator.frame("999001000000001",0,start.plusSeconds(step*20L));
            assertEquals(frame,DemoFleetSimulator.frame("999001000000001",0,start.plusSeconds(step*20L)),"positions are a pure function of time");
            assertTrue(frame.latitude()>-1.40&&frame.latitude()<-1.10&&frame.longitude()>36.65&&frame.longitude()<37.00,"stays in Nairobi");
            assertTrue(frame.odometerM()>=odometer,"odometer never runs backwards");odometer=frame.odometerM();
            if(frame.ignition()){moving=true;assertTrue(frame.speedKph()>0);}else{parked=true;assertEquals(0.0,frame.speedKph());}
        }
        assertTrue(moving&&parked,"a four-hour window includes driving and parking");
    }
}
