package com.trackpro.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.repository.PlatformSettingRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(SupportContactsSecurityTest.Config.class)
class SupportContactsSecurityTest {
    @Configuration @EnableMethodSecurity
    static class Config {
        @Bean PlatformSettingRepository settings() {
            var repository = mock(PlatformSettingRepository.class);
            when(repository.findById("support-contacts")).thenReturn(Optional.empty());
            return repository;
        }
        @Bean SupportContactsController controller(PlatformSettingRepository settings) {
            return new SupportContactsController(settings, new ObjectMapper());
        }
    }
    @Autowired SupportContactsController controller;

    @Test void anonymousCannotReadContacts() {
        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> controller.contacts());
    }
    @Test @WithMockUser(roles = "USER") void tenantsCanReadButCannotChangeGlobalContacts() {
        assertEquals("", controller.contacts().email());
        assertThrows(AccessDeniedException.class, () -> controller.adminContacts());
        assertThrows(AccessDeniedException.class, () -> controller.save(new SupportContactsController.Contacts("", "", "", "", "")));
    }
    @Test @WithMockUser(roles = "ADMIN") void tenantAdminCannotChangeGlobalContacts() {
        assertThrows(AccessDeniedException.class, () -> controller.save(new SupportContactsController.Contacts("", "", "", "", "")));
    }
    @Test @WithMockUser(roles = "SUPER_ADMIN") void rootCanSaveGlobalContacts() {
        var contacts = new SupportContactsController.Contacts("help@example.test", "", "", "Weekdays", "");
        assertEquals(contacts, controller.save(contacts));
        assertEquals("", controller.adminContacts().phone());
    }
}
