package com.trackpro.security;

import com.trackpro.licensing.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.exception.BadRequestException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LicenceGatewayTest {
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),child=UUID.randomUUID(),foreign=UUID.randomUUID();
    final AccountScopeResolver scopes=mock(AccountScopeResolver.class);final AccountTree tree=mock(AccountTree.class);
    final OrganisationRepository accounts=mock(OrganisationRepository.class);final UserRepository users=mock(UserRepository.class);
    JdbcTemplate jdbc;TransactionTemplate tx;LicenceGateway gateway;UserEntity user;
    @BeforeEach void setup(){
        var ds=new DriverManagerDataSource("jdbc:h2:mem:licences_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        jdbc.execute("CREATE TABLE licence_policies(organisation_id UUID PRIMARY KEY,grace_days INT DEFAULT 0,auto_renew BOOLEAN DEFAULT false,lead_days INT DEFAULT 0,authorised_by UUID,token_version BIGINT,updated_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE licence_packs(id UUID PRIMARY KEY,organisation_id UUID,source_pack_id UUID,plan VARCHAR(32),duration_seconds BIGINT,revoked BOOLEAN,created_by UUID,created_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE licence_slots(id UUID PRIMARY KEY,pack_id UUID,mint_pack_id UUID,device_id UUID UNIQUE,remaining_seconds BIGINT,expires_at TIMESTAMP WITH TIME ZONE,assigned_at TIMESTAMP WITH TIME ZONE,auto_renew_attempted_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,name VARCHAR(120),vehicle_plate VARCHAR(32),imei VARCHAR(32),gateway_device_id UUID,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY,name VARCHAR(200),status VARCHAR(32),parent_id UUID)");
        jdbc.execute("CREATE TABLE security_audit_events(id UUID PRIMARY KEY,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP,details VARCHAR(2000))");
        for(UUID id:List.of(own,child,foreign)){var account=new OrganisationEntity();account.setId(id);account.setName("Fixture account");when(accounts.findById(id)).thenReturn(Optional.of(account));jdbc.update("INSERT INTO organisations(id,name,status) VALUES(?,?,?)",id,"Fixture account","Active");}
        user=new UserEntity();user.setId(actor);user.setEnabled(true);var role=new RoleEntity();role.setName(RoleName.SUPER_ADMIN);user.getRoles().add(role);when(users.findById(actor)).thenReturn(Optional.of(user));
        for(var capability:PlatformCapability.values())when(scopes.resolve(capability)).thenReturn(new AccountScopeResolver.Scope(actor,null,true,false,Set.of()));
        when(tree.subtree(own)).thenReturn(Set.of(own,child));
        for(UUID id:List.of(own,child,foreign))when(tree.active(id)).thenReturn(true);
        gateway=new LicenceGateway(new NamedParameterJdbcTemplate(jdbc),scopes,tree,accounts,users,new AuditTrail(jdbc));login();
    }
    void login(){var principal=new TrackProUserPrincipal(actor,"fixture@example.test","",true,List.of("SUPER_ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    UUID issue(int quantity){return tx.execute(status->gateway.issue(new LicenceGateway.InventoryRequest("BASIC_AI",own,quantity,30)));}
    UUID device(UUID account){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,organisation_id,name,vehicle_plate,imei,gateway_device_id) VALUES(?,?,?,?,?,NULL)",id,account,"Fixture vehicle","TEST 001","990000000000001");return id;}
    @Test void inactiveAncestorBlocksIssuanceDelegationAndAssignmentWithoutConsumingSeats(){
        UUID pack=issue(3),vehicle=device(child);
        when(tree.active(child)).thenReturn(false);
        assertThrows(BadRequestException.class,()->tx.execute(status->gateway.delegate(pack,child,1)));
        assertThrows(BadRequestException.class,()->tx.execute(status->gateway.issue(new LicenceGateway.InventoryRequest("BASIC_AI",child,1,30))));
        when(tree.active(child)).thenReturn(true);
        UUID delegated=tx.execute(status->gateway.delegate(pack,child,1));
        when(tree.active(child)).thenReturn(false);
        assertThrows(BadRequestException.class,()->tx.execute(status->gateway.assign(delegated,vehicle,false)));
        assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM licence_slots WHERE device_id IS NULL",Integer.class));
    }
    @Test void catalogueHasExactlyThreeAiPlansAndRejectsLegacyStandalonePlans(){
        assertEquals(List.of("Basic + AI","Video + AI","Advanced + AI"),Arrays.stream(LicencePlan.values()).map(LicencePlan::label).toList());
        for(String value:List.of("basic","fuel_ai","Starter","Enterprise"))assertThrows(BadRequestException.class,()->LicencePlan.parse(value));
        assertFalse(LicencePlan.BASIC_AI.supports("video"));assertTrue(LicencePlan.VIDEO_AI.supports("video"));assertFalse(LicencePlan.VIDEO_AI.supports("fuel"));assertTrue(LicencePlan.ADVANCED_AI.supports("fuel"));
    }
    @Test void issueAndDelegateConserveTheOriginalSeats(){
        UUID pack=issue(4);UUID delegated=tx.execute(status->gateway.delegate(pack,child,2));
        assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM licence_slots",Integer.class));
        var rows=gateway.inventory(null,0,20,"").getContent();assertEquals(2,rows.size());assertEquals(4,rows.stream().mapToLong(LicenceGateway.Pack::quantity).sum());
        assertEquals(2,rows.stream().filter(row->row.id().equals(delegated)).findFirst().orElseThrow().available());
        assertThrows(BadRequestException.class,()->tx.execute(status->gateway.delegate(pack,child,3)));
        assertEquals(4,jdbc.queryForObject("SELECT count(*) FROM licence_slots",Integer.class));
    }
    @Test void onlyRootCanMintOrRevokeAndTenantDelegationCannotReachASibling(){
        UUID pack=issue(3);user.getRoles().iterator().next().setName(RoleName.TENANT_ADMIN);
        assertThrows(AccessDeniedException.class,()->issue(1));assertThrows(AccessDeniedException.class,()->gateway.revoke(pack));
        assertThrows(AccessDeniedException.class,()->tx.execute(status->gateway.delegate(pack,foreign,1)));
        assertNotNull(tx.execute(status->gateway.delegate(pack,child,1)));
    }
    @Test void assignmentIsIdempotentAndDoesNotRestartTheClock(){
        UUID pack=issue(1),device=device(own);var first=tx.execute(status->gateway.assign(pack,device,false));
        var repeated=tx.execute(status->gateway.assign(pack,device,false));assertEquals(first.slotId(),repeated.slotId());assertEquals(first.expiresAt(),repeated.expiresAt());
        assertEquals(1,gateway.consumption(null,0,20,"").getTotalElements());
    }
    @Test void wrongAccountCannotConsumeInventory(){
        UUID pack=issue(1),device=device(foreign);assertThrows(BadRequestException.class,()->tx.execute(status->gateway.assign(pack,device,false)));
        assertEquals(1,gateway.inventory(own,0,20,"").getContent().get(0).available());
    }
    @Test void releasePreservesOnlyRemainingTimeAndExpiredSeatsDoNotRegenerate(){
        UUID pack=issue(1),device=device(own);tx.execute(status->gateway.assign(pack,device,false));
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",Timestamp.from(Instant.now().plusSeconds(3600)),device);
        tx.executeWithoutResult(status->gateway.release(device));Long remaining=jdbc.queryForObject("SELECT remaining_seconds FROM licence_slots",Long.class);assertTrue(remaining>3500&&remaining<=3600);
        var reused=tx.execute(status->gateway.assign(pack,device,false));assertTrue(reused.remainingSeconds()<=3600);
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",Timestamp.from(Instant.now().minusSeconds(60)),device);
        tx.executeWithoutResult(status->gateway.release(device));assertThrows(BadRequestException.class,()->tx.execute(status->gateway.assign(pack,device,false)));
    }
    @Test void renewalUsesAFreshSeatAndCarriesTimeWithoutDuplicatingCredit(){
        UUID pack=issue(2),device=device(own);var first=tx.execute(status->gateway.assign(pack,device,false));
        var renewal=tx.execute(status->gateway.assign(pack,device,true));assertNotEquals(first.slotId(),renewal.slotId());assertEquals(first.expiresAt().plusSeconds(30L*86400),renewal.expiresAt());
        assertEquals(0,jdbc.queryForObject("SELECT remaining_seconds FROM licence_slots WHERE id=?",Long.class,first.slotId()));
    }
    @Test void revocationCascadesAndReleasedRevokedSeatsStayExhausted(){
        UUID source=issue(2);UUID delegated=tx.execute(status->gateway.delegate(source,child,1));UUID device=device(child);tx.execute(status->gateway.assign(delegated,device,false));
        tx.executeWithoutResult(status->gateway.revoke(source));assertEquals("Revoked",gateway.consumption(null,0,20,"").getContent().get(0).status());
        tx.executeWithoutResult(status->gateway.release(device));assertEquals(0,gateway.inventory(child,0,20,"").getContent().get(0).available());
        assertThrows(BadRequestException.class,()->tx.execute(status->gateway.delegate(delegated,foreign,1)));
    }
    @Test void foreignReadsAndInvalidBoundsAreRejected(){
        when(scopes.resolve(PlatformCapability.LICENCE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,false,Set.of(own)));
        assertThrows(AccessDeniedException.class,()->gateway.inventory(foreign,0,20,""));assertThrows(BadRequestException.class,()->gateway.inventory(null,0,101,""));
    }
    @Test void licenceGateChecksPlanExpiryAndRootFleetConsumption(){
        var gate=new DeviceLicenceGate(new NamedParameterJdbcTemplate(jdbc));UUID vehicle=device(own);
        assertFalse(gate.permits(vehicle,"control"));UUID basic=issue(1);tx.execute(status->gateway.assign(basic,vehicle,false));
        assertTrue(gate.permits(vehicle,"control"));assertTrue(gate.permits(vehicle,"ai"));assertFalse(gate.permits(vehicle,"fuel"));assertFalse(gate.permits(vehicle,"video"));
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",Timestamp.from(Instant.now().minusSeconds(1)),vehicle);
        assertFalse(gate.permits(vehicle,"control"));tx.executeWithoutResult(status->gateway.release(vehicle));
        UUID advanced=tx.execute(status->gateway.issue(new LicenceGateway.InventoryRequest("ADVANCED_AI",own,1,30)));tx.execute(status->gateway.assign(advanced,vehicle,false));
        assertTrue(gate.permits(vehicle,"fuel"));assertTrue(gate.permits(vehicle,"video"));tx.executeWithoutResult(status->gateway.revoke(advanced));assertFalse(gate.permits(vehicle,"video"));
    }
    @Test void attachedCameraInheritsOnlyItsOwnAccountVehicleLicence(){
        UUID vehicle=device(own),camera=device(own);jdbc.update("UPDATE devices SET gateway_device_id=? WHERE id=?",vehicle,camera);
        UUID pack=tx.execute(status->gateway.issue(new LicenceGateway.InventoryRequest("VIDEO_AI",own,1,30)));tx.execute(status->gateway.assign(pack,vehicle,false));
        var gate=new DeviceLicenceGate(new NamedParameterJdbcTemplate(jdbc));assertTrue(gate.permits(camera,"video"));assertFalse(gate.permits(camera,"fuel"));
        jdbc.update("UPDATE devices SET organisation_id=? WHERE id=?",foreign,camera);assertFalse(gate.permits(camera,"video"));
    }
    @Test void batchedEntitlementsCheckEveryAncestorAndRejectCycles(){
        UUID vehicle=device(own);UUID pack=issue(1);tx.execute(status->gateway.assign(pack,vehicle,false));var gate=new DeviceLicenceGate(new NamedParameterJdbcTemplate(jdbc));
        jdbc.update("UPDATE organisations SET parent_id=? WHERE id=?",child,own);assertEquals(Set.of(vehicle),gate.permitted(List.of(vehicle),"history"));
        jdbc.update("UPDATE organisations SET status='Suspended' WHERE id=?",child);assertFalse(gate.permits(vehicle,"history"));
        jdbc.update("UPDATE organisations SET status='Active',parent_id=? WHERE id=?",own,child);assertFalse(gate.permits(vehicle,"history"));
        assertThrows(BadRequestException.class,()->gate.permitted(java.util.Collections.nCopies(201,vehicle),"history"));
    }
    @Test void eligibleDeviceSearchIsBoundedAndConfinedToSelectedAccount(){
        device(own);device(foreign);var result=gateway.devices(own,0,20,"9900");assertEquals(1,result.getTotalElements());
        when(scopes.resolve(PlatformCapability.DEVICE_READ)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,false,Set.of(own)));
        assertThrows(AccessDeniedException.class,()->gateway.devices(foreign,0,20,""));
    }
    @Test void concurrentAssignmentsCannotSpendTheLastSeatTwice()throws Exception{
        UUID pack=issue(1),one=device(own),two=device(own);var executor=Executors.newFixedThreadPool(2);
        try{var attempts=executor.invokeAll(List.<Callable<Boolean>>of(()->attempt(pack,one),()->attempt(pack,two)));int accepted=0;for(var attempt:attempts)if(attempt.get())accepted++;assertEquals(1,accepted);assertEquals(1,gateway.consumption(null,0,20,"").getTotalElements());}
        finally{executor.shutdownNow();}
    }
    @Test void reconciliationBalancesDelegationAndDetectsWrongAccountAssignments(){
        var report=new LicenceReconciliation(new NamedParameterJdbcTemplate(jdbc),new com.fasterxml.jackson.databind.ObjectMapper(),users);
        UUID pack=issue(4);UUID delegated=tx.execute(status->gateway.delegate(pack,child,2));UUID vehicle=device(child);tx.execute(status->gateway.assign(delegated,vehicle,false));
        var balanced=report.list(0,20,"").getContent().get(0);assertEquals(4L,balanced.issued());assertEquals(4,balanced.held());assertEquals(1,balanced.active());assertEquals(3,balanced.available());assertEquals("Balanced",balanced.status());
        jdbc.update("UPDATE devices SET organisation_id=? WHERE id=?",foreign,vehicle);
        var invalid=report.list(0,20,"").getContent().get(0);assertEquals(1,invalid.invalid());assertEquals("Needs attention",invalid.status());
    }
    @Test void reconciliationCannotAssumeStockIsBalancedWithoutItsIssuanceAudit(){
        var report=new LicenceReconciliation(new NamedParameterJdbcTemplate(jdbc),new com.fasterxml.jackson.databind.ObjectMapper(),users);UUID pack=issue(1);
        jdbc.update("UPDATE security_audit_events SET details='{}' WHERE subject_id=?",pack);
        var row=report.list(0,20,"").getContent().get(0);assertNull(row.issued());assertEquals("Audit unavailable",row.status());
        user.getRoles().iterator().next().setName(RoleName.PLATFORM_ADMIN);assertThrows(AccessDeniedException.class,()->report.list(0,20,""));
    }
    boolean attempt(UUID pack,UUID device){login();try{tx.execute(status->gateway.assign(pack,device,false));return true;}catch(BadRequestException unavailable){return false;}finally{SecurityContextHolder.clearContext();}}
    LicenceLifecycle lifecycle(){return new LicenceLifecycle(new NamedParameterJdbcTemplate(jdbc),scopes,tree,users,gateway,new AuditTrail(jdbc),tx.getTransactionManager());}
    void approveAutomatic(int lead){tx.executeWithoutResult(status->lifecycle().save(own,0,true,lead));for(var capability:PlatformCapability.values())when(scopes.forVerifiedActor(actor,capability)).thenReturn(new AccountScopeResolver.Scope(actor,own,true,false,Set.of()));}
    Instant expiresSoon(UUID vehicle){var expiry=Instant.now().plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",Timestamp.from(expiry),vehicle);return expiry;}
    @Test void graceIsRootControlledAndRevocationOrDisabledAncestorStillOverridesIt(){
        var vehicle=device(own);var pack=issue(1);tx.execute(status->gateway.assign(pack,vehicle,false));
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",Timestamp.from(Instant.now().minusSeconds(60)),vehicle);
        var gate=new DeviceLicenceGate(new NamedParameterJdbcTemplate(jdbc));assertFalse(gate.permits(vehicle,"control"));
        tx.executeWithoutResult(status->lifecycle().save(own,2,false,0));assertTrue(gate.permits(vehicle,"control"));
        assertEquals("Grace",gateway.consumption(own,0,20,"").getContent().get(0).status());
        user.getRoles().iterator().next().setName(RoleName.TENANT_ADMIN);
        assertThrows(AccessDeniedException.class,()->tx.executeWithoutResult(status->lifecycle().save(own,3,false,0)));
        jdbc.update("UPDATE organisations SET status='Suspended' WHERE id=?",own);assertFalse(gate.permits(vehicle,"control"));
        jdbc.update("UPDATE organisations SET status='Active' WHERE id=?",own);jdbc.update("UPDATE licence_packs SET revoked=true WHERE id=?",pack);assertFalse(gate.permits(vehicle,"control"));
    }
    @Test void automaticRenewalConsumesSamePlanStockOnceAndRequiresCurrentApproval(){
        var vehicle=device(own);var pack=issue(3);tx.execute(status->gateway.assign(pack,vehicle,false));var expiry=expiresSoon(vehicle);approveAutomatic(2);
        assertEquals(Boolean.TRUE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));
        assertEquals(Boolean.FALSE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));
        assertEquals(expiry.plusSeconds(30L*86400),gateway.consumption(own,0,20,"").getContent().get(0).expiresAt());
        assertEquals(1,gateway.inventory(own,0,20,"").getContent().get(0).available());
        var next=expiresSoon(vehicle);user.setEnabled(false);assertEquals(Boolean.FALSE,tx.execute(status->gateway.renewAutomatically(vehicle,next)));
    }
    @Test void automaticRenewalDoesNotFabricateStockAndSurvivesTheApproversPasswordChange(){
        var vehicle=device(own);var pack=issue(1);tx.execute(status->gateway.assign(pack,vehicle,false));var expiry=expiresSoon(vehicle);approveAutomatic(1);
        assertEquals(Boolean.FALSE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));assertEquals(expiry,gateway.consumption(own,0,20,"").getContent().get(0).expiresAt());
        // A new session or password (token version) keeps the approval; current roles and scope are what is re-verified.
        issue(1);user.setTokenVersion(user.getTokenVersion()+1);assertEquals(Boolean.TRUE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));
    }
    @Test void automaticScanIsBoundedAndWorksWithoutAnHttpSecurityContext(){
        var vehicle=device(own);var pack=issue(2);tx.execute(status->gateway.assign(pack,vehicle,false));var expiry=expiresSoon(vehicle);approveAutomatic(1);
        SecurityContextHolder.clearContext();
        // The scan opens its own independent transactions for each marker and attempt.
        lifecycle().renewDue();
        login();assertEquals(expiry.plusSeconds(30L*86400),gateway.consumption(own,0,20,"").getContent().get(0).expiresAt());
    }
    @Test void twoRenewalWorkersCannotConsumeTwoSeatsForTheSameExpiry()throws Exception{
        var vehicle=device(own);var pack=issue(3);tx.execute(status->gateway.assign(pack,vehicle,false));var expiry=expiresSoon(vehicle);approveAutomatic(1);
        var executor=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
        Callable<Boolean> attempt=()->{gate.await();return tx.execute(status->gateway.renewAutomatically(vehicle,expiry));};
        try{var first=executor.submit(attempt);var second=executor.submit(attempt);gate.countDown();assertNotEquals(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS));
            assertEquals(1,gateway.inventory(own,0,20,"").getContent().get(0).available());
        }finally{executor.shutdownNow();}
    }
    @Test void trialAccountsRequireAnIssuedFiniteSeatAndNeverReceiveImplicitAccess(){
        jdbc.update("UPDATE organisations SET status='Trial' WHERE id=?",own);
        var account=new OrganisationEntity();account.setId(own);account.setName("Trial fixture");account.setStatus("Trial");when(accounts.findById(own)).thenReturn(Optional.of(account));
        var vehicle=device(own);var gate=new DeviceLicenceGate(new NamedParameterJdbcTemplate(jdbc));assertFalse(gate.permits(vehicle,"control"));
        var pack=issue(1);tx.execute(status->gateway.assign(pack,vehicle,false));assertTrue(gate.permits(vehicle,"control"));
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",Timestamp.from(Instant.now().minusSeconds(1)),vehicle);assertFalse(gate.permits(vehicle,"control"));
    }
    long accessible(Instant now){return jdbc.queryForObject("SELECT count(*) FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id WHERE s.device_id IS NOT NULL AND "+LicenceExpirySql.ACCESS_UNTIL+">?",Long.class,LicenceTime.bind(now));}
    @Test void accessEndsExactlyAtExpiryAndExactlyAtWholeGraceDays(){
        var vehicle=device(own);var pack=issue(1);tx.execute(status->gateway.assign(pack,vehicle,false));
        Instant expiry=Instant.parse("2026-11-20T10:00:00Z");jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",LicenceTime.bind(expiry),vehicle);
        assertEquals(1,accessible(expiry.minusNanos(1000)));assertEquals(0,accessible(expiry));
        tx.executeWithoutResult(status->lifecycle().save(own,1,false,0));
        assertEquals(1,accessible(expiry.plusSeconds(86400).minusNanos(1000)));assertEquals(0,accessible(expiry.plusSeconds(86400)));
    }
    @Test void londonDaylightSavingFallbackDoesNotShiftLicenceTimes(){
        var previous=TimeZone.getDefault();
        try{
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
            // 00:30Z and 01:30Z are both 01:30 on London wall clocks on 25 October 2026.
            Instant first=Instant.parse("2026-10-25T00:30:00Z"),second=Instant.parse("2026-10-25T01:30:00Z");
            var vehicle=device(own);var pack=issue(1);tx.execute(status->gateway.assign(pack,vehicle,false));
            jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",LicenceTime.bind(second),vehicle);
            assertEquals(second,LicenceTime.read(jdbc.queryForObject("SELECT expires_at FROM licence_slots WHERE device_id=?",Object.class,vehicle)));
            assertEquals(second,gateway.consumption(own,0,20,"").getContent().get(0).expiresAt());
            assertEquals(1,accessible(second.minusSeconds(1)));assertEquals(0,accessible(second));assertEquals(1,accessible(first));
            jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",LicenceTime.bind(first),vehicle);
            assertEquals(first,LicenceTime.read(jdbc.queryForObject("SELECT expires_at FROM licence_slots WHERE device_id=?",Object.class,vehicle)));
            assertEquals(0,accessible(first));
        }finally{TimeZone.setDefault(previous);}
    }
    @Test void automaticRenewalNeverRevivesSeatsLapsedBeyondGraceAndMargin(){
        var vehicle=device(own);var pack=issue(3);tx.execute(status->gateway.assign(pack,vehicle,false));approveAutomatic(1);
        var stale=Instant.now().minusSeconds(LicenceGateway.lapseLimitSeconds(0)+3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",LicenceTime.bind(stale),vehicle);
        assertEquals(Boolean.FALSE,tx.execute(status->gateway.renewAutomatically(vehicle,stale)));
        lifecycle().renewDue();assertEquals(stale,gateway.consumption(own,0,20,"").getContent().get(0).expiresAt());
        assertNull(jdbc.queryForObject("SELECT auto_renew_attempted_at FROM licence_slots WHERE device_id=?",Object.class,vehicle));
        var recent=Instant.now().minusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",LicenceTime.bind(recent),vehicle);
        lifecycle().renewDue();var renewed=gateway.consumption(own,0,20,"").getContent().get(0).expiresAt();
        assertTrue(renewed.isAfter(Instant.now().plusSeconds(29L*86400)),"lapsed seat inside the window renews from now");
    }
    @Test void failingRenewalCommitsItsAttemptMarkerBacksOffAndDoesNotBlockOthers(){
        UUID pack=issue(4);UUID delegated=tx.execute(status->gateway.delegate(pack,child,2));
        var failing=device(child);tx.execute(status->gateway.assign(delegated,failing,false));
        var healthy=device(own);tx.execute(status->gateway.assign(pack,healthy,false));
        approveAutomatic(1);tx.executeWithoutResult(status->lifecycle().save(child,0,true,1));
        // The failing seat expires first so it is scanned first.
        var failingExpiry=Instant.now().plusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        jdbc.update("UPDATE licence_slots SET expires_at=? WHERE device_id=?",LicenceTime.bind(failingExpiry),failing);var healthyExpiry=expiresSoon(healthy);
        when(tree.active(child)).thenThrow(new IllegalStateException("simulated hierarchy failure"));
        lifecycle().renewDue();
        var marker=jdbc.queryForObject("SELECT auto_renew_attempted_at FROM licence_slots WHERE device_id=?",Object.class,failing);
        assertNotNull(marker,"marker must survive the failed attempt's rollback");
        assertEquals(failingExpiry,gateway.consumption(child,0,20,"").getContent().get(0).expiresAt());
        assertEquals(healthyExpiry.plusSeconds(30L*86400),gateway.consumption(own,0,20,"").getContent().get(0).expiresAt());
        lifecycle().renewDue();
        assertEquals(LicenceTime.read(marker),LicenceTime.read(jdbc.queryForObject("SELECT auto_renew_attempted_at FROM licence_slots WHERE device_id=?",Object.class,failing)),"recent failures are skipped during backoff");
        jdbc.update("UPDATE licence_slots SET auto_renew_attempted_at=? WHERE device_id=?",LicenceTime.bind(Instant.now().minus(LicenceLifecycle.RETRY_BACKOFF).minusSeconds(60)),failing);
        reset(tree);when(tree.subtree(own)).thenReturn(Set.of(own,child));for(UUID id:List.of(own,child,foreign))when(tree.active(id)).thenReturn(true);
        lifecycle().renewDue();
        assertEquals(failingExpiry.plusSeconds(30L*86400),gateway.consumption(child,0,20,"").getContent().get(0).expiresAt());
    }
    @Test void crossedManualAndAutomaticRenewalsLockPacksInOneOrder()throws Exception{
        for(int round=0;round<5;round++){
            jdbc.update("DELETE FROM licence_slots");jdbc.update("DELETE FROM licence_packs");jdbc.update("DELETE FROM licence_policies");
            UUID first=issue(2);jdbc.update("UPDATE licence_packs SET created_at=? WHERE id=?",LicenceTime.bind(Instant.now().minusSeconds(60)),first);
            UUID second=issue(2);var automatic=device(own);var manual=device(own);
            tx.execute(status->gateway.assign(second,automatic,false));tx.execute(status->gateway.assign(second,manual,false));
            var expiry=expiresSoon(automatic);approveAutomatic(1);
            // Automatic: current=second, stock=first. Manual: current=second, source=first. Old code locked these in opposite orders.
            var executor=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
            try{
                var renewal=executor.submit(()->{start.await();return tx.execute(status->gateway.renewAutomatically(automatic,expiry));});
                var operator=executor.submit(()->{start.await();login();try{return tx.execute(status->gateway.assign(first,manual,true))!=null;}finally{SecurityContextHolder.clearContext();}});
                start.countDown();
                assertEquals(Boolean.TRUE,renewal.get(20,TimeUnit.SECONDS));assertEquals(Boolean.TRUE,operator.get(20,TimeUnit.SECONDS));
            }finally{executor.shutdownNow();}
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM licence_slots WHERE pack_id=? AND device_id IS NULL AND remaining_seconds>0",Integer.class,first));
        }
    }
    @Test void rootCannotMoveOneTenantsStockToAnUnrelatedTenantButCanDistributePlatformInventory(){
        UUID pack=issue(2);
        assertThrows(AccessDeniedException.class,()->tx.execute(status->gateway.delegate(pack,foreign,1)));
        assertEquals(2,gateway.inventory(own,0,20,"").getContent().get(0).available());
        UUID platform=com.trackpro.service.DefaultTenant.ID;var account=new OrganisationEntity();account.setId(platform);account.setName("Platform fixture");
        when(accounts.findById(platform)).thenReturn(Optional.of(account));when(tree.active(platform)).thenReturn(true);when(tree.subtree(platform)).thenReturn(Set.of(platform));
        jdbc.update("INSERT INTO organisations(id,name,status) VALUES(?,?,?)",platform,"Platform fixture","Active");
        UUID stock=tx.execute(status->gateway.issue(new LicenceGateway.InventoryRequest("BASIC_AI",platform,2,30)));
        assertNotNull(tx.execute(status->gateway.delegate(stock,foreign,1)));
        user.getRoles().iterator().next().setName(RoleName.TENANT_ADMIN);
        assertThrows(AccessDeniedException.class,()->tx.execute(status->gateway.delegate(stock,own,1)));
    }
    @Test void approvalSurvivesTheApproversNewSessionButNotLosingTheirRole(){
        var vehicle=device(own);var pack=issue(2);tx.execute(status->gateway.assign(pack,vehicle,false));var expiry=expiresSoon(vehicle);approveAutomatic(1);
        assertTrue(lifecycle().get(own).approvalCurrent());user.setTokenVersion(user.getTokenVersion()+1);
        assertTrue(lifecycle().get(own).approvalCurrent());
        user.setEnabled(false);assertFalse(lifecycle().get(own).approvalCurrent());assertEquals(Boolean.FALSE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));
        user.setEnabled(true);assertEquals(Boolean.TRUE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));
    }
    @Test void deletedApproverStopsRenewalWithoutRemovingRootGrantedGrace(){
        var vehicle=device(own);var pack=issue(2);tx.execute(status->gateway.assign(pack,vehicle,false));var expiry=expiresSoon(vehicle);approveAutomatic(1);
        tx.executeWithoutResult(status->lifecycle().save(own,2,true,1));
        // PostgreSQL's ON DELETE SET NULL preserves the configuration while removing renewal authority.
        jdbc.update("UPDATE licence_policies SET authorised_by=NULL WHERE organisation_id=?",own);
        assertFalse(lifecycle().get(own).approvalCurrent());assertEquals(2,lifecycle().get(own).graceDays());
        assertEquals(Boolean.FALSE,tx.execute(status->gateway.renewAutomatically(vehicle,expiry)));
    }
}
