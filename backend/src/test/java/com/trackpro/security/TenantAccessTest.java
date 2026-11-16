package com.trackpro.security;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.exception.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantAccessTest {
    final UserRepository users=mock(UserRepository.class);final DeviceRepository devices=mock(DeviceRepository.class);
    final TenantAccess access=new TenantAccess(users,devices);final UUID actor=UUID.randomUUID(),organisation=UUID.randomUUID();
    void login(boolean root,boolean assigned){
        var user=new UserEntity();ReflectionTestUtils.setField(user,"id",actor);
        if(assigned){var org=new OrganisationEntity();ReflectionTestUtils.setField(org,"id",organisation);user.setOrganisation(org);}
        when(users.findById(actor)).thenReturn(Optional.of(user));
        var principal=new TrackProUserPrincipal(actor,"user@example.test","",true,List.of(root?"SUPER_ADMIN":"VIEWER"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void anonymousAccessIsDeniedBeforeAnyRepositoryRead(){assertThrows(UnauthorizedException.class,access::resolve);verifyNoInteractions(users,devices);}
    @Test void foreignDriverUsesScopedQueryAndNeverUnscopedLookup(){login(false,true);UUID foreign=UUID.randomUUID();assertThrows(NotFoundException.class,()->access.driver(foreign));verify(users).findAccessibleScorecardSubject(foreign,actor,organisation);verify(users,never()).findById(foreign);}
    @Test void nullOrganisationDoesNotGrantOtherPersonalRecords(){login(false,false);assertThrows(NotFoundException.class,()->access.organisation(organisation));UUID foreign=UUID.randomUUID();assertThrows(NotFoundException.class,()->access.driver(foreign));verify(users).findAccessibleScorecardSubject(foreign,actor,new UUID(0,0));}
    @Test void ownOrganisationPassesButForeignOrganisationIsHidden(){login(false,true);assertDoesNotThrow(()->access.organisation(organisation));assertThrows(NotFoundException.class,()->access.organisation(UUID.randomUUID()));}
    @Test void rootHasExplicitUnscopedSubjectAccess(){login(true,true);UUID subject=UUID.randomUUID();var driver=new UserEntity();when(users.findById(subject)).thenReturn(Optional.of(driver));assertSame(driver,access.driver(subject));assertDoesNotThrow(()->access.organisation(UUID.randomUUID()));}
    @Test void deviceAccessDelegatesToOwnerAssignmentOrganisationQuery(){login(false,true);UUID device=UUID.randomUUID();assertThrows(NotFoundException.class,()->access.device(device));verify(devices).findByIdAndOwnerOrOrganisation(device,actor,organisation);verify(devices,never()).findById(device);}
}
