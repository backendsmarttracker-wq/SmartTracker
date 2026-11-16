package com.trackpro.security;

import com.trackpro.exception.*;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.PlatformGrantService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlatformGrantServiceTest {
    final UserRepository users=mock(UserRepository.class);final OrganisationRepository accounts=mock(OrganisationRepository.class);final PlatformAdminGrantRepository grants=mock(PlatformAdminGrantRepository.class);final RefreshTokenRepository refresh=mock(RefreshTokenRepository.class);final AuditTrail audit=mock(AuditTrail.class);
    final PlatformGrantService service=new PlatformGrantService(users,accounts,grants,refresh,audit);
    final UUID target=UUID.randomUUID(),account=UUID.randomUUID();
    UserEntity prepare(RoleName targetRole){
        var user=new UserEntity();user.setId(target);var role=new RoleEntity();role.setName(targetRole);user.getRoles().add(role);when(users.findForAuthenticationUpdate(target)).thenReturn(Optional.of(user));when(accounts.existsById(account)).thenReturn(true);return user;
    }
    void login(String role){var principal=new TrackProUserPrincipal(UUID.randomUUID(),"actor@example.test","",true,List.of(role));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void lowerRolesCannotDelegatePlatformAuthority(){for(String role:List.of("PLATFORM_ADMIN","TENANT_ADMIN","ADMIN","VIEWER")){login(role);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.replace(target,List.of()));}verifyNoInteractions(users,grants,refresh,audit);}
    @Test void rootAuthorityCannotBeEditedThroughDelegation(){login("SUPER_ADMIN");prepare(RoleName.SUPER_ADMIN);assertThrows(BadRequestException.class,()->service.replace(target,List.of()));verifyNoInteractions(grants,refresh,audit);}
    @Test void everyScopeMustBeExplicitAndValidBeforeReplacingExistingGrants(){
        login("SUPER_ADMIN");prepare(RoleName.PLATFORM_ADMIN);
        assertThrows(BadRequestException.class,()->service.replace(target,List.of(new PlatformGrantService.Grant(PlatformCapability.DEVICE_READ,null,false))));
        assertThrows(BadRequestException.class,()->service.replace(target,List.of(new PlatformGrantService.Grant(PlatformCapability.DEVICE_READ,account,true))));
        var grant=new PlatformGrantService.Grant(PlatformCapability.DEVICE_READ,account,false);assertThrows(BadRequestException.class,()->service.replace(target,List.of(grant,grant)));
        verify(grants,never()).deleteByUserId(any());verifyNoInteractions(refresh,audit);
    }
    @Test void validReplacementRevokesSessionsAndAuditsTheExactChange(){
        login("SUPER_ADMIN");var user=prepare(RoleName.PLATFORM_ADMIN);var requested=List.of(new PlatformGrantService.Grant(PlatformCapability.DEVICE_READ,account,false));
        assertEquals(requested,service.replace(target,requested));assertEquals(1,user.getTokenVersion());verify(grants).deleteByUserId(target);verify(grants).saveAll(anyList());verify(refresh).revokeAllForUser(eq(target),any());verify(audit).grantsChanged(any(),eq(target),eq(List.of()),argThat(rows->rows.size()==1&&rows.get(0).getOrganisationId().equals(account)&&rows.get(0).getCapability()==PlatformCapability.DEVICE_READ));
    }
    @Test void emptyReplacementRevokesExistingAuthorityWithoutCreatingGlobalFallback(){login("SUPER_ADMIN");prepare(RoleName.PLATFORM_ADMIN);assertTrue(service.replace(target,List.of()).isEmpty());verify(grants).deleteByUserId(target);verify(refresh).revokeAllForUser(eq(target),any());}
}
