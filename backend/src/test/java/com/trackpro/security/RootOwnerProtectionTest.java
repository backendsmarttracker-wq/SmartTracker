package com.trackpro.security;

import com.trackpro.dto.admin.AdminCreateUserRequest;
import com.trackpro.exception.BadRequestException;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.AdminUserService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RootOwnerProtectionTest {
    final UserRepository users=mock(UserRepository.class);
    final RefreshTokenRepository refresh=mock(RefreshTokenRepository.class);
    final AdminUserService service=new AdminUserService(users,mock(RoleRepository.class),mock(OrganisationRepository.class),refresh,mock(PasswordEncoder.class));
    UserEntity account(RoleName name){var user=new UserEntity();user.setId(UUID.randomUUID());var role=new RoleEntity();role.setName(name);user.getRoles().add(role);when(users.findById(user.getId())).thenReturn(Optional.of(user));return user;}
    @Test void administrativeCreationCannotMintAnotherRootOwner(){
        assertThrows(BadRequestException.class,()->service.create(new AdminCreateUserRequest("owner@example.test","Owner",UUID.randomUUID().toString(),"SUPER_ADMIN",null)));
        verify(users,never()).save(any());
    }
    @Test void rootDeletionAndDisableAreRejectedBeforeMutation(){
        var owner=account(RoleName.SUPER_ADMIN);
        assertThrows(BadRequestException.class,()->service.delete(owner.getId()));assertThrows(BadRequestException.class,()->service.setEnabled(owner.getId(),false));
        assertTrue(owner.isEnabled());verify(users,never()).delete(any());verify(users,never()).save(any());verifyNoInteractions(refresh);
    }
    @Test void ordinaryAccountDisableStillRevokesItsSessions(){
        var user=account(RoleName.VIEWER);when(users.save(user)).thenReturn(user);
        service.setEnabled(user.getId(),false);assertFalse(user.isEnabled());assertEquals(1,user.getTokenVersion());verify(refresh).revokeAllForUser(eq(user.getId()),any());
    }
}
