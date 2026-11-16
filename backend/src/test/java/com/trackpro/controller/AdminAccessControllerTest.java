package com.trackpro.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.BadRequestException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AdminAccessControllerTest {
    final UserRepository users=mock(UserRepository.class);final RoleRepository roles=mock(RoleRepository.class);final FleetRecordRepository records=mock(FleetRecordRepository.class);final RefreshTokenRepository refresh=mock(RefreshTokenRepository.class);final PasswordEncoder passwords=mock(PasswordEncoder.class);final ApplicationEventPublisher events=mock(ApplicationEventPublisher.class);
    final AdminAccessController controller=new AdminAccessController(users,roles,records,refresh,new ObjectMapper(),passwords,events);final UserEntity root=new UserEntity(),target=new UserEntity();
    @BeforeEach void setup(){root.setId(UUID.randomUUID());root.setEmail("root@example.test");root.setPasswordHash("test-hash");target.setId(UUID.randomUUID());target.setEmail("target@example.test");var role=new RoleEntity();role.setName(RoleName.VIEWER);target.getRoles().add(role);when(users.findById(root.getId())).thenReturn(Optional.of(root));when(users.findById(target.getId())).thenReturn(Optional.of(target));when(passwords.matches("test-password","test-hash")).thenReturn(true);var principal=new TrackProUserPrincipal(root.getId(),root.getEmail(),"",true,List.of("SUPER_ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,"",principal.getAuthorities()));}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void assignsExistingProfileAndRevokesCurrentTokens(){var id=UUID.randomUUID();var profile=new FleetRecord();profile.setRecordType("OPS_ROLE_PROFILE");profile.setActive(true);profile.setPayload("{\"baseRole\":\"FLEET_MANAGER\"}");when(records.findById(id)).thenReturn(Optional.of(profile));var role=new RoleEntity();role.setName(RoleName.FLEET_MANAGER);when(roles.findByName(RoleName.FLEET_MANAGER)).thenReturn(Optional.of(role));var result=controller.assign(target.getId(),new AdminAccessController.Assignment(id));assertEquals(id,target.getAccessProfileId());assertEquals(RoleName.FLEET_MANAGER,target.getRoles().iterator().next().getName());assertEquals(1,target.getTokenVersion());assertEquals(true,result.get("sessionsRevoked"));verify(refresh).revokeAllForUser(eq(target.getId()),any());}
    @Test void profilesCannotElevateToRoot(){var id=UUID.randomUUID();var profile=new FleetRecord();profile.setRecordType("OPS_ROLE_PROFILE");profile.setActive(true);profile.setPayload("{\"baseRole\":\"SUPER_ADMIN\"}");when(records.findById(id)).thenReturn(Optional.of(profile));assertThrows(BadRequestException.class,()->controller.assign(target.getId(),new AdminAccessController.Assignment(id)));verify(users,never()).save(any());}
    @Test void rootAssignmentsCannotBeReplaced(){var role=new RoleEntity();role.setName(RoleName.SUPER_ADMIN);target.getRoles().add(role);assertThrows(BadRequestException.class,()->controller.assign(target.getId(),new AdminAccessController.Assignment(null)));}
    @Test void resetsRequirePasswordAndTargetEmailConfirmation(){assertThrows(BadRequestException.class,()->controller.reset(new AdminAccessController.ResetRequest(target.getId(),"REVOKE_SESSIONS",target.getEmail(),"wrong")));assertThrows(BadRequestException.class,()->controller.reset(new AdminAccessController.ResetRequest(target.getId(),"REVOKE_SESSIONS","other@example.test","test-password")));verifyNoInteractions(refresh);}
    @Test void revocationIncrementsTheAccessTokenVersion(){controller.reset(new AdminAccessController.ResetRequest(target.getId(),"REVOKE_SESSIONS",target.getEmail(),"test-password"));assertEquals(1,target.getTokenVersion());verify(refresh).revokeAllForUser(eq(target.getId()),any());verify(users).save(target);}
    @Test void preferenceResetUsesOnlySelectedUsersPreferenceRecords(){var preference=new FleetRecord();when(records.findByCreatedByIdAndRecordTypeOrderByUpdatedAtDesc(target.getId(),"PREFERENCES")).thenReturn(List.of(preference));var result=controller.reset(new AdminAccessController.ResetRequest(target.getId(),"RESET_PREFERENCES",target.getEmail(),"test-password"));assertEquals(1,result.get("changed"));verify(records).deleteAll(List.of(preference));verify(records,never()).findByRecordTypeOrderByUpdatedAtDesc(anyString());assertEquals(0,target.getTokenVersion());}
}
