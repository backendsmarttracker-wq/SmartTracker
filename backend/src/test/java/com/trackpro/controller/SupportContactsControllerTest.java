package com.trackpro.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.PlatformSetting;
import com.trackpro.repository.PlatformSettingRepository;
import jakarta.validation.Validation;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SupportContactsControllerTest {
    @Test void returnsEmptyChannelsUntilConfigured() {
        var repository = mock(PlatformSettingRepository.class);
        when(repository.findById("support-contacts")).thenReturn(Optional.empty());
        var contacts = new SupportContactsController(repository, new ObjectMapper()).contacts();
        assertEquals("", contacts.email());
        assertEquals("", contacts.whatsapp());
        verify(repository, never()).save(any());
    }
    @Test void savesAndReadsTheSamePlatformRecord() {
        var repository = mock(PlatformSettingRepository.class);
        var row = new PlatformSetting("support-contacts", "{}");
        when(repository.findById("support-contacts")).thenReturn(Optional.of(row));
        var controller = new SupportContactsController(repository, new ObjectMapper());
        var contacts = new SupportContactsController.Contacts(" help@example.test ", "+2348000000000", "", "Weekdays", "https://example.test/help");
        controller.save(contacts);
        verify(repository).save(row);
        assertEquals("help@example.test", controller.contacts().email());
        assertEquals("https://example.test/help", controller.contacts().helpUrl());
    }
    @Test void rejectsUnsafeContactLinksAndAllowsClearingChannels() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertFalse(validator.validate(new SupportContactsController.Contacts("invalid", "x", "", "", "javascript:alert(1)")).isEmpty());
            assertTrue(validator.validate(new SupportContactsController.Contacts(null, null, null, null, null)).isEmpty());
        }
    }
}
