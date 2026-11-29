package com.trackpro;

import com.fasterxml.jackson.databind.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest @AutoConfigureMockMvc(print=MockMvcPrint.NONE) @ActiveProfiles("test")
class AccountHierarchyIntegrationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @org.springframework.test.context.bean.override.mockito.MockitoBean com.trackpro.security.ControlReauthTokens reauth;
    @Autowired MockMvc http;@Autowired ObjectMapper mapper;@Autowired OrganisationRepository accounts;@Autowired UserRepository users;@Autowired RoleRepository roles;@Autowired DeviceRepository devices;@Autowired FleetRecordRepository records;@Autowired JwtService jwt;@Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired RealtimeFleetAccess realtime;@Autowired TripRepository trips;
    @Autowired FuelReadingRepository fuelReadings;@Autowired DashcamEventRepository cameraEvents;
    @Autowired com.trackpro.ai.insight.FleetInsightEngine insightEngine;
    @Autowired com.trackpro.ai.insight.FleetInsightRepository insightRows;
    @Autowired TelemetryEventRepository telemetryRows;@Autowired MaintenanceRepository maintenanceRows;
    @Autowired com.trackpro.alert.service.AlertService alertsService;@Autowired com.trackpro.service.AlertRuleService alertRules;
    @Autowired com.trackpro.alert.service.AlertEmailOutbox emailOutbox;
    @Autowired org.springframework.jdbc.core.JdbcTemplate fixtureJdbc;
    @Autowired com.trackpro.licensing.LicenceLifecycle licenceLifecycle;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping") org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping routeMappings;
    @Autowired org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter httpAdapter;
    @Autowired com.trackpro.telemetry.TelemetryService telemetryIngestion;
    OrganisationEntity account(OrganisationEntity parent){var row=new OrganisationEntity();row.setName("Verification account");row.setSlug("verify-"+UUID.randomUUID());row.setAdminEmail("contact@example.test");row.setVehicleLimit(20);if(parent!=null)row.setParentId(parent.getId());return accounts.saveAndFlush(row);}
    UserEntity user(RoleName role,OrganisationEntity account){var row=new UserEntity();row.setEmail("verify-"+UUID.randomUUID()+"@example.test");row.setDisplayName("Verification user");row.setPasswordHash(encoder.encode(UUID.randomUUID().toString()));row.setOrganisation(account);row.setRoles(new LinkedHashSet<>(List.of(roles.findByName(role).orElseThrow())));return users.saveAndFlush(row);}
    String token(UserEntity user){return "Bearer "+jwt.createAccessToken(new TrackProUserPrincipal(user.getId(),user.getEmail(),"",true,user.getRoles().stream().map(role->role.getName().name()).toList()),Instant.now());}
    JsonNode json(org.springframework.test.web.servlet.MvcResult result)throws Exception{return mapper.readTree(result.getResponse().getContentAsString());}
    String body(Object body)throws Exception{return mapper.writeValueAsString(body);}
    @Test @SuppressWarnings("removal") void httpJsonConverterUsesThePinnedCompatibilityMapper(){
        var converter=httpAdapter.getMessageConverters().stream().filter(candidate->candidate.canWrite(Map.class,MediaType.APPLICATION_JSON)).findFirst().orElseThrow();
        var compatibility=assertInstanceOf(org.springframework.http.converter.json.MappingJackson2HttpMessageConverter.class,converter);
        assertEquals("2.21.8",compatibility.getObjectMapper().version().toString());
    }
    @Test void tenantAdministratorsCanReadOwnInsightsButCannotSelectForeignAccountsOrPlatformHealth()throws Exception{
        var own=account(null);var foreign=account(null);var tenant=user(RoleName.TENANT_ADMIN,own);var viewer=user(RoleName.VIEWER,own);
        http.perform(get("/api/v1/assistant/insights").header("Authorization",token(tenant))).andExpect(status().isOk());
        http.perform(get("/api/v1/assistant/insights").param("organisationId",foreign.getId().toString()).header("Authorization",token(tenant))).andExpect(status().isForbidden());
        http.perform(get("/api/v1/assistant/insights-admin-health").header("Authorization",token(tenant))).andExpect(status().isForbidden());
        http.perform(get("/api/v1/assistant/insights").header("Authorization",token(viewer))).andExpect(status().isForbidden());
    }
    @Test void everyProtectedApiRouteRejectsAnonymousRequestsBeforeAnyActionRuns()throws Exception{
        SecurityContextHolder.clearContext();var checked=new TreeSet<String>();var evidence=new ArrayList<String>();
        for(var entry:routeMappings.getHandlerMethods().entrySet())for(String route:entry.getKey().getPatternValues()){
            if(!route.startsWith("/api/"))continue;
            if(route.startsWith("/api/v1/auth/")||route.startsWith("/api/v1/webhooks/"))continue;
            if(route.startsWith("/api/v1/public/video-evidence/")) {
                String publicUrl=route.replaceAll("\\{[^}]+\\}",UUID.randomUUID().toString());
                assertEquals(404,http.perform(get(publicUrl)).andReturn().getResponse().getStatus(),"Missing evidence token must disclose nothing");continue;
            }
            if(route.startsWith("/api/v1/video/vendor-webhooks/")) {
                String webhook=route.replaceAll("\\{[^}]+\\}",UUID.randomUUID().toString());
                int rejected=http.perform(post(webhook).contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus();
                assertTrue(rejected>=400&&rejected<500,"Unsigned vendor hooks must be rejected");continue;
            }
            if(route.equals("/api/v1/public/location-shares/{token}")) {
                // This read is intentionally public; an invalid token must disclose nothing.
                assertEquals(404,http.perform(get("/api/v1/public/location-shares/invalid")).andReturn().getResponse().getStatus());
                continue;
            }
            if(route.startsWith("/api/v1/sms/inbound")&&entry.getValue().getMethodAnnotation(org.springframework.security.access.prepost.PreAuthorize.class)==null)continue;
            for(var verb:entry.getKey().getMethodsCondition().getMethods()){
                String key=verb+" "+route;if(!checked.add(key))continue;
                String url=route.replaceAll("\\{[^}]+\\}",UUID.randomUUID().toString());
                int result=http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(verb.name()),url)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus();
                assertEquals(401,result,key);evidence.add(verb+","+route+","+result);
            }
        }
        assertTrue(checked.size()>140,"Protected route scan is unexpectedly incomplete");
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/anonymous-route-acceptance.csv"),"method,path,status\n"+String.join("\n",evidence)+"\n");
    }
    @Test void lifecycleHttpPolicyIsScopedAndTheRealScheduledGatewayConservesStock()throws Exception{
        var organisation=account(null);var foreign=account(null);var root=user(RoleName.SUPER_ADMIN,null);var admin=user(RoleName.TENANT_ADMIN,organisation);var viewer=user(RoleName.VIEWER,organisation);
        String owner=token(root),tenant=token(admin);
        var d=new DeviceEntity();d.setImei("88"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Lifecycle fixture");d.setOrganisation(organisation);d=devices.saveAndFlush(d);
        var issued=json(http.perform(post("/api/v1/licences").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
            .content(body(Map.of("plan","BASIC_AI","organisationId",organisation.getId(),"quantity",2,"durationDays",30)))).andExpect(status().isCreated()).andReturn());
        http.perform(post("/api/v1/licences/"+issued.path("id").asText()+"/assign").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
            .content(body(Map.of("deviceId",d.getId())))).andExpect(status().isOk());
        var policy=new LinkedHashMap<String,Object>(Map.of("organisationId",organisation.getId(),"graceDays",1,"autoRenew",true,"leadDays",2));
        http.perform(post("/api/v1/licences/policy").header("Authorization",tenant).contentType(MediaType.APPLICATION_JSON).content(body(policy))).andExpect(status().isForbidden());
        policy.put("graceDays",0);http.perform(post("/api/v1/licences/policy").header("Authorization",tenant).contentType(MediaType.APPLICATION_JSON).content(body(policy))).andExpect(status().isOk());
        http.perform(post("/api/v1/licences/policy").header("Authorization",token(viewer)).contentType(MediaType.APPLICATION_JSON).content(body(policy))).andExpect(status().isForbidden());
        http.perform(get("/api/v1/licences/policy").param("organisationId",foreign.getId().toString()).header("Authorization",tenant)).andExpect(status().isForbidden());
        policy.put("graceDays",1);http.perform(post("/api/v1/licences/policy").header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(policy))).andExpect(status().isOk());
        fixtureJdbc.update("UPDATE licence_policies SET token_version=token_version-1 WHERE organisation_id=?",organisation.getId());
        // A changed session/password version no longer cancels the approval; current role and scope are re-verified instead.
        var sessionChanged=json(http.perform(get("/api/v1/licences/policy").param("organisationId",organisation.getId().toString()).header("Authorization",owner)).andExpect(status().isOk()).andReturn());assertTrue(sessionChanged.path("approvalCurrent").asBoolean());
        var renewedApproval=json(http.perform(post("/api/v1/licences/policy").header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(policy))).andExpect(status().isOk()).andReturn());assertTrue(renewedApproval.path("approvalCurrent").asBoolean());
        Instant expiry=Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        fixtureJdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",java.sql.Timestamp.from(expiry),d.getId());SecurityContextHolder.clearContext();
        licenceLifecycle.renewDue();licenceLifecycle.renewDue();
        assertEquals(expiry.plusSeconds(30L*86400),fixtureJdbc.queryForObject("SELECT expires_at FROM licence_slots WHERE device_id=?",java.sql.Timestamp.class,d.getId()).toInstant());
        assertEquals(2,fixtureJdbc.queryForObject("SELECT count(*) FROM licence_slots WHERE pack_id=?",Integer.class,UUID.fromString(issued.path("id").asText())));
    }
    @Test void committedAlertPersistsEmailIntentAndDisabledRecipientCancelsIt()throws Exception{
        var organisation=account(null);alertRules.seedDefaults(organisation);var admin=user(RoleName.TENANT_ADMIN,organisation);
        var d=new DeviceEntity();d.setImei("88"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Email fixture");d.setOrganisation(organisation);d=devices.saveAndFlush(d);
        http.perform(put("/api/v1/telemetry/alert-settings/powerCut").header("Authorization",token(admin)).contentType(MediaType.APPLICATION_JSON)
            .content(body(Map.of("alertTitle","Power cut","subUserName","all","vehicleGroupName","all","vehicleIds",List.of(d.getId()),"emailNotifications",true)))).andExpect(status().isOk());
        alertsService.fire(com.trackpro.alert.dto.AlertEvent.builder().deviceId(d.getId()).imei(d.getImei()).orgId(organisation.getId()).alertType(com.trackpro.alert.AlertType.POWER_CUT)
            .severity(com.trackpro.alert.AlertSeverity.HIGH).message("Fixture power event").alertTime(Instant.now()).build());
        assertEquals(1,fixtureJdbc.queryForObject("SELECT count(*) FROM alert_email_deliveries WHERE user_id=? AND status='PENDING'",Integer.class,admin.getId()));
        admin.setEnabled(false);users.saveAndFlush(admin);emailOutbox.drain();
        assertEquals("SKIPPED",fixtureJdbc.queryForObject("SELECT status FROM alert_email_deliveries WHERE user_id=?",String.class,admin.getId()));
    }
    @Test void everyBaseRoleHasMeasuredDirectoryWriteAndPrivilegedBoundaries()throws Exception{
        var own=account(null);var child=account(own);var foreign=account(null);String marker="Matrix-"+UUID.randomUUID();
        var ids=new ArrayList<UUID>();
        for(var organisation:List.of(own,child,foreign)){
            var d=new DeviceEntity();d.setImei("88"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName(marker);d.setOrganisation(organisation);ids.add(devices.saveAndFlush(d).getId());
        }
        for(var role:RoleName.values()){
            boolean superTier=role==RoleName.SUPER_ADMIN||role==RoleName.PLATFORM_SUPER_ADMIN;
            String auth=token(user(role,superTier?null:own));
            var result=http.perform(get("/api/v1/devices").param("search",marker).header("Authorization",auth)).andReturn();
            if(role==RoleName.PLATFORM_ADMIN)assertEquals(403,result.getResponse().getStatus(),role.name());
            else{
                assertEquals(200,result.getResponse().getStatus(),role.name());
                int expected=superTier?3:role==RoleName.ADMIN||role==RoleName.TENANT_ADMIN?2:1;
                assertEquals(expected,json(result).path("totalElements").asInt(),role.name());
            }
            int privileged=http.perform(get("/api/v1/admin/users").header("Authorization",auth)).andReturn().getResponse().getStatus();
            assertEquals(superTier?200:403,privileged,role.name());
            int written=http.perform(put("/api/v1/devices/"+ids.get(0)).header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("name",marker)))).andReturn().getResponse().getStatus();
            boolean writer=Set.of(RoleName.SUPER_ADMIN,RoleName.PLATFORM_SUPER_ADMIN,RoleName.TENANT_ADMIN,RoleName.ADMIN,RoleName.FLEET_MANAGER).contains(role);
            assertEquals(writer?200:403,written,role.name());
            // Password confirmation is satisfied here so the scope/licence boundary itself is what is asserted.
            org.mockito.Mockito.when(reauth.consume(org.mockito.ArgumentMatchers.eq("confirmed"),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(ids.get(2)),org.mockito.ArgumentMatchers.eq("IMMOBILISE"),org.mockito.ArgumentMatchers.any())).thenReturn(true);
            int foreignCommand=http.perform(post("/api/v1/devices/"+ids.get(2)+"/immobilise").header("Authorization",auth).header("Idempotency-Key",UUID.randomUUID()).header("X-Reauth-Token","confirmed")).andReturn().getResponse().getStatus();
            assertTrue(foreignCommand==403||foreignCommand==404,role+" must not command an unlicensed or foreign fixture");
        }
    }
    @Test void notificationPreferencesReadSavedDescendantVehiclesAndRejectForeignChoices()throws Exception{
        var parent=account(null);var child=account(parent);var foreign=account(null);var admin=user(RoleName.TENANT_ADMIN,parent);String auth=token(admin);
        var d=new DeviceEntity();d.setImei("88"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Preference fixture");d.setOrganisation(child);d=devices.saveAndFlush(d);
        var request=new LinkedHashMap<String,Object>(Map.of("alertTitle","Overspeed","subUserName","all","vehicleGroupName","all","vehicleIds",List.of(d.getId()),"webNotifications",true,"emailNotifications",true));
        http.perform(put("/api/v1/telemetry/alert-settings/overspeed").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isOk());
        var saved=json(http.perform(get("/api/v1/telemetry/alert-settings/overspeed").header("Authorization",auth)).andExpect(status().isOk()).andReturn());
        assertEquals(d.getId().toString(),saved.path("vehicleIds").get(0).asText());
        var listed=json(http.perform(get("/api/v1/telemetry/alert-settings").header("Authorization",auth)).andExpect(status().isOk()).andReturn());assertEquals(1,listed.size());
        var other=new DeviceEntity();other.setImei("88"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));other.setName("Foreign preference fixture");other.setOrganisation(foreign);other=devices.saveAndFlush(other);
        request.put("vehicleIds",List.of(other.getId()));http.perform(put("/api/v1/telemetry/alert-settings/overspeed").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isNotFound());
    }
    @Test void telemetryRetransmissionsAreIdempotentAndAnInvalidRecordIsQuarantinedWithoutRollingBackValidSiblings(){
        var organisation=account(null);var d=new DeviceEntity();d.setImei("88"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Ingestion fixture");d.setOrganisation(organisation);d=devices.saveAndFlush(d);
        var frame=com.trackpro.telemetry.DeviceFrame.builder().imei(d.getImei()).eventTime(Instant.now().minusSeconds(30)).latitude(6.5).longitude(3.4).speedKph(0d).ignition(false).build();
        assertEquals(2,telemetryIngestion.ingestPacket(List.of(frame,frame)));
        assertEquals(1,telemetryRows.findByDeviceIdOrderByReceivedAtDesc(d.getId(),org.springframework.data.domain.PageRequest.of(0,10)).getTotalElements());
        var valid=com.trackpro.telemetry.DeviceFrame.builder().imei(d.getImei()).eventTime(Instant.now()).latitude(6.6).longitude(3.5).build();
        var invalid=com.trackpro.telemetry.DeviceFrame.builder().imei(d.getImei()).eventTime(Instant.now()).latitude(Double.NaN).longitude(3.5).build();
        // Per-record contract: the valid sibling commits, the invalid record is counted in quarantine, the packet is handled.
        assertEquals(2,telemetryIngestion.ingestPacket(List.of(valid,invalid)));
        assertEquals(2,telemetryRows.findByDeviceIdOrderByReceivedAtDesc(d.getId(),org.springframework.data.domain.PageRequest.of(0,10)).getTotalElements());
        assertEquals(1,fixtureJdbc.queryForObject("SELECT rejected_count FROM telemetry_rejections WHERE device_id=? AND reason='NON_FINITE_MEASUREMENT'",Long.class,d.getId()));
        assertEquals(2,telemetryIngestion.ingestPacket(List.of(valid,invalid)));
        assertEquals(2,telemetryRows.findByDeviceIdOrderByReceivedAtDesc(d.getId(),org.springframework.data.domain.PageRequest.of(0,10)).getTotalElements());
        var unknown=com.trackpro.telemetry.DeviceFrame.builder().imei("77"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L))).eventTime(Instant.now()).latitude(6.6).longitude(3.5).build();
        assertThrows(IllegalArgumentException.class,()->telemetryIngestion.ingestPacket(List.of(unknown)));
    }
    @Test void backgroundInsightsUseRealChildScopeAndResolveCompletedUnlinkedWork()throws Exception{
        var parent=account(null);var child=account(parent);var root=user(RoleName.SUPER_ADMIN,null);String auth=token(root);
        var d=new DeviceEntity();d.setImei("89"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Ownerless insight vehicle");d.setDeviceType("Tracker");d.setOrganisation(child);d=devices.saveAndFlush(d);
        var pack=json(http.perform(post("/api/v1/licences").header("Authorization",auth).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("plan","ADVANCED_AI","organisationId",child.getId(),"quantity",1,"durationDays",30)))).andExpect(status().isCreated()).andReturn());
        http.perform(post("/api/v1/licences/"+pack.path("id").asText()+"/assign").header("Authorization",auth).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("deviceId",d.getId())))).andExpect(status().isOk());
        var work=new MaintenanceRecord();work.setOrganisation(child);work.setCreatedBy(root);work.setTask("Unlinked inspection");work.setDueDate(java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1));work=maintenanceRows.saveAndFlush(work);
        SecurityContextHolder.clearContext();insightEngine.scheduledScan();assertEquals("healthy",insightEngine.health().status());
        var offline=insightRows.findOpen("VEHICLE_OFFLINE:"+d.getId(),null,child.getId()).orElseThrow();assertNull(offline.getUserId());assertEquals(child.getId(),offline.getOrganisationId());
        var due=insightRows.findOpen("MAINTENANCE_OVERDUE:"+work.getId(),root.getId(),child.getId()).orElseThrow();assertEquals("WORK_ORDER",due.getEntityType());assertEquals(work.getId(),due.getEntityId());
        var telemetry=new TelemetryEvent();telemetry.setDevice(d);telemetry.setEventTime(Instant.now());telemetry.setReceivedAt(Instant.now());telemetryRows.saveAndFlush(telemetry);
        work.setStatus("DONE");maintenanceRows.saveAndFlush(work);insightEngine.scheduledScan();assertEquals("healthy",insightEngine.health().status());
        assertEquals("RESOLVED",insightRows.findById(offline.getId()).orElseThrow().getStatus());assertEquals("RESOLVED",insightRows.findById(due.getId()).orElseThrow().getStatus());
    }
    @Test void tenantAdministratorCreatesOnlyChildrenAndCannotMintPlatformRoles()throws Exception{
        var parent=account(null);var foreign=account(null);var admin=user(RoleName.TENANT_ADMIN,parent);String auth=token(admin);
        var payload=new LinkedHashMap<String,Object>(Map.of("name","Child verification","slug","child-"+UUID.randomUUID(),"adminEmail","child@example.test","plan","Basic + AI","vehicleLimit",10,"parentId",parent.getId()));
        var created=json(http.perform(post("/api/v1/accounts").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(payload))).andExpect(status().isCreated()).andReturn());UUID child=UUID.fromString(created.path("id").asText());assertEquals(parent.getId().toString(),created.path("parentId").asText());
        payload.put("slug","foreign-"+UUID.randomUUID());payload.put("parentId",foreign.getId());http.perform(post("/api/v1/accounts").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(payload))).andExpect(status().isForbidden());
        payload.remove("parentId");http.perform(post("/api/v1/accounts").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(payload))).andExpect(status().isForbidden());
        String secret=UUID.randomUUID().toString();var member=Map.of("displayName","Tenant member","email","member-"+UUID.randomUUID()+"@example.test","password",secret,"role","TENANT_ADMIN");
        http.perform(post("/api/v1/accounts/"+child+"/users").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(member))).andExpect(status().isCreated());
        var elevated=new LinkedHashMap<String,Object>(member);elevated.put("role","PLATFORM_ADMIN");elevated.put("email","operator-"+UUID.randomUUID()+"@example.test");http.perform(post("/api/v1/accounts/"+child+"/users").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(elevated))).andExpect(status().isBadRequest());
        http.perform(get("/api/v1/accounts/"+foreign.getId()+"/users").header("Authorization",auth)).andExpect(status().isForbidden());
        http.perform(delete("/api/v1/accounts/"+parent.getId()).header("Authorization",auth)).andExpect(status().isBadRequest());assertTrue(accounts.existsById(parent.getId()));
    }
    @Test void parentSuspensionRevokesDescendantSessionsAndReactivationDoesNotReviveThem()throws Exception{
        var parent=account(null);var child=account(parent);var member=user(RoleName.VIEWER,child);var root=user(RoleName.SUPER_ADMIN,null);String old=token(member),owner=token(root);
        http.perform(get("/api/v1/devices").header("Authorization",old)).andExpect(status().isOk());
        http.perform(put("/api/v1/accounts/"+parent.getId()).header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("status","Suspended","vehicleLimit",0)))).andExpect(status().isOk());
        http.perform(get("/api/v1/devices").header("Authorization",old)).andExpect(status().isUnauthorized());
        http.perform(put("/api/v1/accounts/"+parent.getId()).header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("status","Active","vehicleLimit",0)))).andExpect(status().isOk());
        http.perform(get("/api/v1/devices").header("Authorization",old)).andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/devices").header("Authorization",token(users.findById(member.getId()).orElseThrow()))).andExpect(status().isOk());
    }
    @Test void personalAssignmentCannotCrossTenantMembershipAndFuelOnlyProfilesCanUseFuelWorkspace()throws Exception{
        var own=account(null);var foreign=account(null);var viewer=user(RoleName.VIEWER,own);var wrong=new DeviceEntity();wrong.setImei(String.format("99%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));wrong.setName("Foreign verification");wrong.setOrganisation(foreign);wrong.setOwner(viewer);wrong=devices.saveAndFlush(wrong);
        String auth=token(viewer);http.perform(get("/api/v1/devices/"+wrong.getId()).header("Authorization",auth)).andExpect(status().isNotFound());
        http.perform(get("/api/v1/telemetry/latest").param("deviceId",wrong.getId().toString()).header("Authorization",auth)).andExpect(status().isNotFound());
        var profile=new FleetRecord();profile.setName("Fuel verification profile");profile.setRecordType("OPS_ROLE_PROFILE");profile.setOrganisation(own);profile.setPayload("{\"fuelAccess\":\"READ\"}");profile=records.saveAndFlush(profile);viewer.setAccessProfileId(profile.getId());users.saveAndFlush(viewer);
        String fuelAuth=token(viewer);http.perform(get("/api/v1/devices").header("Authorization",fuelAuth)).andExpect(status().isForbidden());
        var response=json(http.perform(get("/api/v1/fuel/sensors").header("Authorization",fuelAuth)).andExpect(status().isOk()).andReturn());assertTrue(response.path("content").isArray());
        profile.setPayload("{\"reportsAccess\":\"READ\",\"fuelAccess\":\"NONE\"}");records.saveAndFlush(profile);
        http.perform(get("/api/v1/reports/fuel-consumption").header("Authorization",token(users.findById(viewer.getId()).orElseThrow())).param("from",Instant.now().minusSeconds(3600).toString()).param("to",Instant.now().toString())).andExpect(status().isForbidden());
    }
    @Test void maintenanceUsesDescendantScopeSearchStatusAndAuditedMutations()throws Exception{
        var parent=account(null);var child=account(parent);var foreign=account(null);var admin=user(RoleName.TENANT_ADMIN,parent);String auth=token(admin);
        var request=new LinkedHashMap<String,Object>(Map.of("task","Verification oil service","organisationId",child.getId(),"status","PENDING","cost",1200,"notes","Maintenance verification"));
        var created=json(http.perform(post("/api/v1/maintenance").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isCreated()).andReturn());
        String id=created.path("id").asText();assertEquals(child.getId().toString(),created.path("organisationId").asText());
        var listed=json(http.perform(get("/api/v1/maintenance").header("Authorization",auth).param("organisationId",child.getId().toString()).param("search","oil service").param("size","1")).andExpect(status().isOk()).andReturn());assertEquals(1,listed.path("totalElements").asInt());assertEquals(id,listed.path("content").get(0).path("id").asText());
        var report=json(http.perform(get("/api/v1/reports/maintenance-history").header("Authorization",auth).param("organisationId",child.getId().toString()).param("from",Instant.now().minusSeconds(3600).toString()).param("to",Instant.now().plusSeconds(1).toString())).andExpect(status().isOk()).andReturn());assertEquals(1,report.path("totalElements").asInt());assertEquals(id,report.path("content").get(0).path("id").asText());
        http.perform(get("/api/v1/maintenance").header("Authorization",auth).param("organisationId",foreign.getId().toString())).andExpect(status().isForbidden());
        http.perform(get("/api/v1/reports/maintenance-history").header("Authorization",auth).param("organisationId",foreign.getId().toString()).param("from",Instant.now().minusSeconds(3600).toString()).param("to",Instant.now().toString())).andExpect(status().isForbidden());
        http.perform(get("/api/v1/maintenance").header("Authorization",auth).param("size","201")).andExpect(status().isBadRequest());
        request.put("status","DONE");var done=json(http.perform(put("/api/v1/maintenance/"+id).header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isOk()).andReturn());assertFalse(done.path("completedAt").isNull());
        request.put("status","IN_PROGRESS");var reopened=json(http.perform(put("/api/v1/maintenance/"+id).header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isOk()).andReturn());assertTrue(reopened.path("completedAt").isNull());
        var filtered=json(http.perform(get("/api/v1/maintenance").header("Authorization",auth).param("status","DONE")).andExpect(status().isOk()).andReturn());assertEquals(0,filtered.path("totalElements").asInt());
        request.put("organisationId",foreign.getId());http.perform(put("/api/v1/maintenance/"+id).header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isBadRequest());
        String viewer=token(user(RoleName.VIEWER,child));request.put("organisationId",child.getId());http.perform(post("/api/v1/maintenance").header("Authorization",viewer).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isForbidden());
        http.perform(delete("/api/v1/maintenance/"+id).header("Authorization",auth)).andExpect(status().isNoContent());
    }
    @Test void maintenanceRejectsUnlicensedLinkedWorkAndCrossTenantDevices()throws Exception{
        var own=account(null);var foreign=account(null);var admin=user(RoleName.TENANT_ADMIN,own);String auth=token(admin);
        var device=new DeviceEntity();device.setImei("98"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));device.setName("Maintenance fixture");device.setOrganisation(own);device=devices.saveAndFlush(device);
        var request=new LinkedHashMap<String,Object>(Map.of("task","Linked inspection","deviceId",device.getId()));
        http.perform(post("/api/v1/maintenance").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isForbidden());
        request.put("organisationId",foreign.getId());http.perform(post("/api/v1/maintenance").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isForbidden());
        request.remove("deviceId");request.put("organisationId",own.getId());request.put("cost",-1);http.perform(post("/api/v1/maintenance").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(request))).andExpect(status().isBadRequest());
    }
    @Test void licensedChildReportsAndBackgroundRealtimeLoseAccessAfterRevocation()throws Exception{
        var parent=account(null);var child=account(parent);var admin=user(RoleName.TENANT_ADMIN,parent);var driver=user(RoleName.DRIVER,child);var root=user(RoleName.SUPER_ADMIN,null);String owner=token(root);
        var device=new DeviceEntity();device.setImei("97"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));device.setName("Realtime verification");device.setOrganisation(child);device=devices.saveAndFlush(device);UUID deviceId=device.getId();
        assertFalse(realtime.device(admin.getId(),deviceId,"control"));
        var pack=json(http.perform(post("/api/v1/licences").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("plan","ADVANCED_AI","organisationId",child.getId(),"quantity",1,"durationDays",30)))).andExpect(status().isCreated()).andReturn());String packId=pack.path("id").asText();
        http.perform(post("/api/v1/licences/"+packId+"/assign").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("deviceId",deviceId)))).andExpect(status().isOk());
        var camera=new DeviceEntity();camera.setImei("92"+device.getImei().substring(2));camera.setName("Report camera");camera.setDeviceType("Dashcam");camera.setOrganisation(child);camera.setGatewayDevice(device);camera=devices.saveAndFlush(camera);
        for(int index=0;index<2;index++){var event=new DashcamEvent();event.setDevice(camera);event.setEventType("VERIFICATION");event.setEventTime(Instant.now().minusSeconds(30));event.setSeverity(index==0?"CRITICAL":"INFO");if(index==0)event.setClipUrl("https://example.test/clip.mp4");cameraEvents.saveAndFlush(event);}
        var sensor=new DeviceEntity();sensor.setImei("91"+device.getImei().substring(2));sensor.setName("Report fuel sensor");sensor.setDeviceType("Fuel Sensor");sensor.setOrganisation(child);sensor.setGatewayDevice(device);sensor.setTankCapacityLiters(100d);sensor=devices.saveAndFlush(sensor);
        Instant sampleTime=Instant.now().minusSeconds(60);for(int index=0;index<3;index++){var reading=new FuelReading();reading.setDevice(sensor);reading.setEventTime(index==0?sampleTime:sampleTime.plusSeconds(30));reading.setReceivedAt(sampleTime.plusSeconds(40+index));reading.setFuelLiters(index==0?80d:index==1?77d:76d);fuelReadings.saveAndFlush(reading);}
        assertEquals(76d,fuelReadings.latestSensors(List.of(sensor.getId())).get(0).getFuelLiters());
        String reportFrom=Instant.now().minusSeconds(3600).toString(),reportTo=Instant.now().plusSeconds(60).toString();
        var video=json(http.perform(get("/api/v1/reports/video-analytics").header("Authorization",token(admin)).param("organisationId",child.getId().toString()).param("from",reportFrom).param("to",reportTo)).andExpect(status().isOk()).andReturn());assertEquals(2,video.path("content").get(0).path("eventCount").asInt());assertEquals(1,video.path("content").get(0).path("pendingClips").asInt());
        var fuel=json(http.perform(get("/api/v1/reports/fuel-consumption").header("Authorization",token(admin)).param("organisationId",child.getId().toString()).param("from",reportFrom).param("to",reportTo)).andExpect(status().isOk()).andReturn());assertEquals(4d,fuel.path("content").get(0).path("usedLiters").asDouble());
        SecurityContextHolder.clearContext();assertTrue(java.util.concurrent.CompletableFuture.supplyAsync(()->realtime.device(admin.getId(),deviceId,"control")).join());assertTrue(realtime.device(root.getId(),deviceId,"fuel"));
        var trip=new TripEntity();trip.setDevice(device);trip.setDriver(driver);trip.setStartedAt(Instant.now().minusSeconds(60));trip=trips.saveAndFlush(trip);
        assertTrue(realtime.driverScore(admin.getId(),child.getId(),driver.getId(),trip.getId()));
        http.perform(post("/api/v1/licences/"+packId+"/revoke").header("Authorization",owner).header("Idempotency-Key",UUID.randomUUID())).andExpect(status().isNoContent());
        assertFalse(realtime.device(root.getId(),deviceId,"control"));assertFalse(realtime.device(admin.getId(),deviceId,"fuel"));assertFalse(realtime.driverScore(admin.getId(),child.getId(),driver.getId(),trip.getId()));
        var after=json(http.perform(get("/api/v1/reports/video-analytics").header("Authorization",token(admin)).param("organisationId",child.getId().toString()).param("from",reportFrom).param("to",reportTo)).andExpect(status().isOk()).andReturn());assertEquals(0,after.path("totalElements").asInt());
    }
    @Test void registrationBulkTransferAndUserAssignmentRespectCapacityAndAccountBoundaries()throws Exception{
        var own=account(null);own.setVehicleLimit(1);accounts.saveAndFlush(own);var other=account(null);var admin=user(RoleName.TENANT_ADMIN,own);var root=user(RoleName.SUPER_ADMIN,null);var foreign=user(RoleName.VIEWER,other);String auth=token(admin),owner=token(root);
        var registrationPack=RegistrationLicenceFixture.issue(fixtureJdbc,own.getId(),3);
        String imei="96"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L));
        var created=json(http.perform(post("/api/v1/devices").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("imei",imei,"name","Capacity verification","licencePackId",registrationPack)))).andExpect(status().isOk()).andReturn());String id=created.path("id").asText();
        http.perform(post("/api/v1/devices").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("imei","95"+imei.substring(2),"name","Overflow verification","licencePackId",registrationPack)))).andExpect(status().isBadRequest());
        http.perform(post("/api/v1/admin/devices/bulk").header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("imeis",List.of("94"+imei.substring(2)),"organisationId",own.getId(),"deviceType","GPS")))).andExpect(status().isBadRequest());
        http.perform(patch("/api/v1/admin/devices/"+id+"/assign-user").header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("userId",foreign.getId())))).andExpect(status().isBadRequest());
        http.perform(patch("/api/v1/admin/devices/"+id+"/assign").header("Authorization",owner).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("organisationId",other.getId())))).andExpect(status().isOk());
        http.perform(post("/api/v1/devices").header("Authorization",auth).contentType(MediaType.APPLICATION_JSON).content(body(Map.of("imei","93"+imei.substring(2),"name","Freed capacity verification","licencePackId",registrationPack)))).andExpect(status().isOk());
    }
}
