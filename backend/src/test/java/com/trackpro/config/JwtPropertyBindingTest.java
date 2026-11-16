package com.trackpro.config;

import java.util.*;
import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.*;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import static org.junit.jupiter.api.Assertions.*;

class JwtPropertyBindingTest {
    @Test void canonicalRecordBindsActiveAndPreviousKeys(){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);String key=Base64.getEncoder().encodeToString(bytes);
        var source=new MapConfigurationPropertySource(Map.of("trackpro.security.jwt.issuer","test","trackpro.security.jwt.secret",key,
                "trackpro.security.jwt.key-id","active","trackpro.security.jwt.access-token-ttl","PT15M","trackpro.security.jwt.refresh-token-ttl","P7D",
                "trackpro.security.jwt.previous-keys.retiring",key));
        var props=new Binder(source).bind("trackpro.security.jwt",Bindable.of(TrackProSecurityProperties.class)).get();
        assertEquals("active",props.keyId());assertEquals(Set.of("retiring"),props.previousKeys().keySet());assertTrue(props.secret().equals(key));
    }
}
