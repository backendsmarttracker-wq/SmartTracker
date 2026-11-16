package com.trackpro.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.model.PlatformSetting;
import com.trackpro.repository.PlatformSettingRepository;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SupportContactsController {
    static final String KEY = "support-contacts";
    private final PlatformSettingRepository settings;
    private final ObjectMapper mapper;

    public record Contacts(
            @Email @Size(max = 254) String email,
            @Pattern(regexp = "^$|^\\+?[0-9 ]{7,24}$") String phone,
            @Pattern(regexp = "^$|^\\+?[0-9 ]{7,24}$") String whatsapp,
            @Size(max = 300) String hours,
            @Pattern(regexp = "^$|^https?://[^\\s]+$") @Size(max = 2048) String helpUrl) {
        public Contacts {
            email = clean(email); phone = clean(phone); whatsapp = clean(whatsapp);
            hours = clean(hours); helpUrl = clean(helpUrl);
        }
        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }

    public SupportContactsController(PlatformSettingRepository settings, ObjectMapper mapper) {
        this.settings = settings; this.mapper = mapper;
    }

    @GetMapping("/api/v1/platform/support-contacts")
    @PreAuthorize("isAuthenticated()")
    public Contacts contacts() {
        return settings.findById(KEY).map(setting -> {
            try { return mapper.readValue(setting.getPayload(), Contacts.class); }
            catch (JsonProcessingException error) { throw new IllegalStateException("Support settings could not be read", error); }
        }).orElseGet(() -> new Contacts("", "", "", "", ""));
    }

    @GetMapping("/api/v1/admin/platform/settings/support-contacts")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public Contacts adminContacts() { return contacts(); }

    @PutMapping("/api/v1/admin/platform/settings/support-contacts")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public Contacts save(@Valid @RequestBody Contacts contacts) {
        try {
            String payload = mapper.writeValueAsString(contacts);
            PlatformSetting setting = settings.findById(KEY).orElseGet(() -> new PlatformSetting(KEY, payload));
            setting.setPayload(payload);
            settings.save(setting);
            return contacts;
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Support settings could not be saved", error);
        }
    }
}
