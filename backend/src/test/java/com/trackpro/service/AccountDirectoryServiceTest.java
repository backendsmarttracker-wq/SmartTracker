package com.trackpro.service;

import com.trackpro.dto.organisation.*;
import com.trackpro.exception.*;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.security.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountDirectoryServiceTest {
    final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final AccountScopeResolver scopes=mock(AccountScopeResolver.class);final AccountTree tree=mock(AccountTree.class);
    final AuditTrail audit=mock(AuditTrail.class);final AccountRetentionGuard retention=mock(AccountRetentionGuard.class);
    final AccountSessionRevoker sessions=mock(AccountSessionRevoker.class);
    final AccountDirectoryService service=new AccountDirectoryService(accounts,scopes,tree,audit,retention,sessions);
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),child=UUID.randomUUID(),foreign=UUID.randomUUID();
    OrganisationEntity ownRow,childRow;
    @BeforeEach void setup(){
        ownRow=row(own,null,20);childRow=row(child,own,10);
        for(var cap:PlatformCapability.values())when(scopes.resolve(cap)).thenReturn(new AccountScopeResolver.Scope(actor,own,false,false,Set.of(own,child)));
        when(tree.root(own)).thenReturn(own);when(tree.root(child)).thenReturn(own);when(tree.validateChild(own)).thenReturn(own);
        when(accounts.saveAndFlush(any())).thenAnswer(invocation->invocation.getArgument(0));
    }
    OrganisationEntity row(UUID id,UUID parent,int limit){var row=new OrganisationEntity();row.setId(id);row.setParentId(parent);row.setName("Account");row.setSlug("account-"+id);row.setAdminEmail("account@example.test");row.setVehicleLimit(limit);when(accounts.findById(id)).thenReturn(Optional.of(row));when(accounts.lockById(id)).thenReturn(Optional.of(row));return row;}
    OrganisationCreateRequest create(UUID parent,int limit){return new OrganisationCreateRequest("Child account","child-account","child@example.test","Basic + AI",limit,parent);}
    @Test void liveTrialUsesRequestedDurationAndIssuesFiveFiniteSeats(){
        var licences=mock(com.trackpro.licensing.LicenceGateway.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"trialLicences",licences);
        for(var cap:PlatformCapability.values())when(scopes.resolve(cap)).thenReturn(new AccountScopeResolver.Scope(actor,own,true,false,Set.of()));
        var principal=new TrackProUserPrincipal(actor,"root@example.test","",true,List.of("SUPER_ADMIN"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
        try{
            var before=java.time.Instant.now();
            var value=service.create(new OrganisationCreateRequest("Live prospect","live-prospect","prospect@example.test","Advanced + AI",5,null,30));
            assertEquals("Trial",value.status());assertEquals(5,value.vehicleLimit());assertEquals(3,value.userLimit());
            assertTrue(value.trialExpiresAt().isAfter(before.plus(java.time.Duration.ofDays(30)).minusSeconds(1)));
            assertTrue(value.trialExpiresAt().isBefore(java.time.Instant.now().plus(java.time.Duration.ofDays(30)).plusSeconds(1)));
            verify(licences).issue(new com.trackpro.licensing.LicenceGateway.InventoryRequest("Advanced + AI",value.id(),5,30));
        }finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    }
    @Test void nonRootCannotIssueTrialInventory(){
        var principal=new TrackProUserPrincipal(actor,"tenant@example.test","",true,List.of("TENANT_ADMIN"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
        try{
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.create(new OrganisationCreateRequest("Trial","trial-account","trial@example.test","Basic + AI",5,own,14)));
            verify(accounts,never()).saveAndFlush(any());
        }finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    }
    @Test void tenantCreationRequiresExplicitParentWithinItsTree(){
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.create(create(null,10)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.create(create(foreign,10)));
        verify(accounts,never()).saveAndFlush(any());
        var child=service.create(create(own,10));assertEquals(own,child.parentId());assertFalse(child.platformDefault());verify(audit).account(actor,child.id(),own,"CREATE","Active");
    }
    @Test void deniedParentOrExcessDepthCannotCreatePartialAccount(){
        when(tree.validateChild(own)).thenThrow(new BadRequestException("Parent account is not active"));
        assertThrows(BadRequestException.class,()->service.create(create(own,10)));verify(accounts,never()).saveAndFlush(any());verifyNoInteractions(audit);
    }
    @Test void childLimitsCannotExceedParentAndOwnLimitCannotBeSelfRaised(){
        assertThrows(BadRequestException.class,()->service.create(create(own,21)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(own,new OrganisationUpdateRequest(null,null,null,21)));
        assertThrows(BadRequestException.class,()->service.update(child,new OrganisationUpdateRequest(null,null,null,21)));
        when(accounts.findChildIds(eq(List.of(own)),any())).thenReturn(List.of(child));
        assertThrows(BadRequestException.class,()->service.update(own,new OrganisationUpdateRequest(null,null,null,5)));
    }
    @Test void protectedAndForeignAccountsAreNotMutable(){
        ownRow.setPlatformDefault(true);assertThrows(BadRequestException.class,()->service.update(own,new OrganisationUpdateRequest("Renamed",null,null,0)));
        assertThrows(BadRequestException.class,()->service.delete(own));assertThrows(NotFoundException.class,()->service.get(foreign));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(foreign,new OrganisationUpdateRequest(null,null,"Active",0)));
        verify(accounts,never()).saveAndFlush(any());verify(accounts,never()).delete(any());
    }
    @Test void statusWritesValidateValuesAndAuditWithinTheOperation(){
        assertThrows(BadRequestException.class,()->service.update(child,new OrganisationUpdateRequest(null,null,"anything",0)));
        var value=service.update(child,new OrganisationUpdateRequest(null,null,"Suspended",0));assertEquals("Suspended",value.status());verify(sessions).revoke(child);verify(audit).account(actor,child,own,"UPDATE","Suspended");
    }
    @Test void administratorsCannotSuspendOrChurnTheirOwnAccount(){
        for(String status:List.of("Suspended","Churned","Trial"))assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(own,new OrganisationUpdateRequest(null,null,status,0)),status);
        // Root (global scope) is covered too: its own account is identified the same way.
        for(var cap:PlatformCapability.values())when(scopes.resolve(cap)).thenReturn(new AccountScopeResolver.Scope(actor,own,true,false,Set.of()));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.update(own,new OrganisationUpdateRequest(null,null,"Suspended",0)));
        verify(accounts,never()).saveAndFlush(any());verify(sessions,never()).revoke(any());
        // Re-sending the unchanged status and changing a descendant remain allowed.
        assertEquals("Active",service.update(own,new OrganisationUpdateRequest(null,null,"Active",0)).status());
        assertEquals("Suspended",service.update(child,new OrganisationUpdateRequest(null,null,"Suspended",0)).status());
    }
    @Test void retainedRecordsBlockDeletionAndEmptyDeletionIsAudited(){
        doThrow(new BadRequestException("Account contains records")).when(retention).requireEmpty(child);
        assertThrows(BadRequestException.class,()->service.delete(child));verify(accounts,never()).delete(any());
        doNothing().when(retention).requireEmpty(child);service.delete(child);verify(accounts).delete(childRow);verify(audit).account(actor,child,own,"DELETE","Active");
    }
    @Test void directoryNeverTreatsMissingScopeAsGlobalAndRejectsUnboundedInputs(){
        when(scopes.resolve(PlatformCapability.ACCOUNT_READ)).thenReturn(new AccountScopeResolver.Scope(actor,null,false,false,Set.of()));
        assertThrows(BadRequestException.class,()->service.list(PageRequest.of(0,201),"",null,null));
        assertThrows(BadRequestException.class,()->service.list(PageRequest.of(0,20,Sort.by("password")),"",null,null));
        when(accounts.directory(eq(false),anyCollection(),anyString(),anyString(),anyString(),any())).thenReturn(Page.empty());
        service.list(PageRequest.of(0,20),"!%",null,null);verify(accounts).directory(false,Set.of(new UUID(0,0)),"%!!!%%","","",PageRequest.of(0,20,Sort.by("id")));
    }
}
