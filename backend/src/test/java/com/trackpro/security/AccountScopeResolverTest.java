package com.trackpro.security;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountScopeResolverTest {
    final UserRepository users=mock(UserRepository.class);final PlatformAdminGrantRepository grants=mock(PlatformAdminGrantRepository.class);final AccountTree tree=mock(AccountTree.class);
    final AccountScopeResolver resolver=new AccountScopeResolver(users,grants,tree);
    final UUID actor=UUID.randomUUID(),own=UUID.randomUUID(),child=UUID.randomUUID(),foreign=UUID.randomUUID();
    UserEntity login(RoleName role,boolean assigned){
        var user=new UserEntity();user.setId(actor);var membership=new RoleEntity();membership.setName(role);user.getRoles().add(membership);
        if(assigned){var organisation=new OrganisationEntity();organisation.setId(own);user.setOrganisation(organisation);}
        when(users.findById(actor)).thenReturn(Optional.of(user));when(tree.subtree(own)).thenReturn(new LinkedHashSet<>(List.of(own,child)));when(tree.active(own)).thenReturn(true);
        var principal=new TrackProUserPrincipal(actor,"user@example.test","",true,List.of(role.name()));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));return user;
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void onlyTheCurrentDatabaseRootRoleHasImplicitGlobalAuthority(){login(RoleName.SUPER_ADMIN,false);assertTrue(resolver.resolve(PlatformCapability.DEVICE_MANAGE).global());verifyNoInteractions(grants);}
    @Test void missingOrganisationNeverCreatesPlatformPrivileges(){login(RoleName.ADMIN,false);var scope=resolver.resolve(PlatformCapability.ACCOUNT_MANAGE);assertFalse(scope.global());assertTrue(scope.accountIds().isEmpty());assertFalse(scope.personalAssignments());verifyNoInteractions(grants);}
    @Test void tenantAdministratorGetsOnlyItsDescendantTree(){login(RoleName.TENANT_ADMIN,true);var scope=resolver.resolve(PlatformCapability.USER_MANAGE);assertTrue(scope.permits(own));assertTrue(scope.permits(child));assertFalse(scope.permits(foreign));assertFalse(scope.global());assertFalse(scope.personalAssignments());}
    @Test void verifiedDeliveryActorUsesDatabaseAuthorityWithoutAnHttpSecurityContext(){login(RoleName.TENANT_ADMIN,true);SecurityContextHolder.clearContext();var scope=resolver.forVerifiedActor(actor,PlatformCapability.DEVICE_READ);assertTrue(scope.permits(child));assertFalse(scope.permits(foreign));assertFalse(scope.global());}
    @Test void viewerCannotAcquireWritesThroughAccountMembership(){login(RoleName.VIEWER,true);assertEquals(Set.of(own),resolver.resolve(PlatformCapability.DEVICE_READ).accountIds());assertTrue(resolver.resolve(PlatformCapability.DEVICE_MANAGE).accountIds().isEmpty());}
    @Test void platformAdministratorWithoutGrantsIsDeniedEvenWithAnOrganisation(){login(RoleName.PLATFORM_ADMIN,true);var scope=resolver.resolve(PlatformCapability.DEVICE_READ);assertFalse(scope.global());assertTrue(scope.accountIds().isEmpty());assertFalse(scope.personalAssignments());}
    @Test void delegatedCapabilityDoesNotBecomeAnotherCapabilityOrAnotherTree(){
        login(RoleName.PLATFORM_ADMIN,false);var grant=new PlatformAdminGrant();grant.setOrganisationId(own);grant.setCapability(PlatformCapability.DEVICE_READ);
        when(grants.findByUserIdAndCapability(actor,PlatformCapability.DEVICE_READ)).thenReturn(List.of(grant));
        var scope=resolver.resolve(PlatformCapability.DEVICE_READ);assertTrue(scope.permits(child));assertFalse(scope.permits(foreign));assertTrue(resolver.resolve(PlatformCapability.USER_MANAGE).accountIds().isEmpty());
    }
    @Test void explicitPlatformWideGrantStillDoesNotMakeAnOwnerRole(){
        login(RoleName.PLATFORM_ADMIN,false);var grant=new PlatformAdminGrant();grant.setPlatformWide(true);when(grants.findByUserIdAndCapability(actor,PlatformCapability.DEVICE_READ)).thenReturn(List.of(grant));
        assertTrue(resolver.resolve(PlatformCapability.DEVICE_READ).global());assertFalse(resolver.resolve(PlatformCapability.ACCOUNT_MANAGE).global());
        assertFalse(Arrays.stream(PlatformCapability.values()).anyMatch(capability->capability.name().contains("ROOT")||capability.name().contains("SETTINGS")||capability.name().contains("ISSUE")));
    }
    @Test void roleRemovalAndSuspensionAreRecheckedInsteadOfTrustingTokenClaims(){var user=login(RoleName.SUPER_ADMIN,true);user.getRoles().clear();var role=new RoleEntity();role.setName(RoleName.TENANT_ADMIN);user.getRoles().add(role);assertFalse(resolver.resolve(PlatformCapability.DEVICE_READ).global());user.getOrganisation().setStatus("Suspended");assertTrue(resolver.resolve(PlatformCapability.DEVICE_READ).accountIds().isEmpty());}
}
