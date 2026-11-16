package com.trackpro.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.UserRepository;
import com.trackpro.security.TrackProUserPrincipal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class UserControllerTest {
    @Test
    void updatesOnlyTheAuthenticatedUsersDisplayName() {
        var users = mock(UserRepository.class);
        var id = UUID.randomUUID();
        var user = new UserEntity();
        user.setId(id);
        user.setEmail("fleet@example.com");
        when(users.findById(id)).thenReturn(Optional.of(user));
        var controller = new UserController(users);
        var principal = new TrackProUserPrincipal(id, user.getEmail(), "hash", true, List.of("USER"));
        var result = controller.update(principal, new UserController.ProfileUpdate("  Fleet Manager  "));
        assertEquals("Fleet Manager", result.displayName());
        assertEquals("fleet@example.com", result.email());
        verify(users).save(user);
    }
    @Test
    void rejectsUnauthenticatedProfileChanges() {
        var users = mock(UserRepository.class);
        assertThrows(ResponseStatusException.class, () -> new UserController(users).update(null, new UserController.ProfileUpdate("Name")));
        verifyNoInteractions(users);
    }
}
