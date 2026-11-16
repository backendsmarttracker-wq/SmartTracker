package com.trackpro.security;

import com.trackpro.config.TrackProSecurityProperties;
import java.time.*;
import java.security.SecureRandom;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SigningKeyRotationTest {
    static String key(){byte[] value=new byte[32];new SecureRandom().nextBytes(value);return Base64.getEncoder().encodeToString(value);}
    JwtService jwt(String id,String value,Map<String,String> previous){return new JwtService(new TrackProSecurityProperties("test",value,Duration.ofMinutes(15),Duration.ofDays(7),id,previous));}
    @Test void weakMissingAndSampleKeysAreRejectedWithoutValues(){
        for(String value:List.of("","placeholder","YWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWE="))assertThrows(IllegalStateException.class,()->SigningKeys.decode(value,"TRACKPRO_JWT_SECRET"));
        assertThrows(IllegalStateException.class,()->SigningKeys.decode(null,"TRACKPRO_JWT_SECRET"));
    }
    @Test void rotationAcceptsOverlapAndRejectsRetiredKey(){
        String old=key(),current=key();UUID user=UUID.randomUUID();
        String oldTicket=jwt("old",old,Map.of()).createSocketTicket(user,0,Instant.now());
        var rotated=jwt("new",current,Map.of("old",old));
        assertEquals(user,rotated.subjectAsUserId(rotated.parseSocketTicket(oldTicket)));
        assertThrows(io.jsonwebtoken.JwtException.class,()->jwt("new",current,Map.of()).parseSocketTicket(oldTicket));
        String ticket=rotated.createSocketTicket(user,0,Instant.now());
        assertEquals(user,rotated.subjectAsUserId(rotated.parseSocketTicket(ticket)));
        assertThrows(io.jsonwebtoken.JwtException.class,()->rotated.parseAndValidate(ticket));
    }
    @Test void purposeIssuerAndUnknownKeyAreRejected(){
        String material=key();var service=jwt("first",material,Map.of());
        String noKid=io.jsonwebtoken.Jwts.builder().issuer("test").subject(UUID.randomUUID().toString()).expiration(Date.from(Instant.now().plusSeconds(60))).signWith(SigningKeys.decode(material,"key")).compact();
        assertThrows(io.jsonwebtoken.JwtException.class,()->service.parseAndValidate(noKid));
        var principal=new TrackProUserPrincipal(UUID.randomUUID(),"test@example.test","",true,List.of("VIEWER"));
        String access=service.createAccessToken(principal,Instant.now());assertNotNull(service.parseAndValidate(access));assertThrows(io.jsonwebtoken.JwtException.class,()->service.parseSocketTicket(access));
    }
    @Test void propertyDiagnosticsDoNotRevealSecret(){String value=key();var props=new TrackProSecurityProperties("test",value,Duration.ofMinutes(1),Duration.ofDays(1));assertFalse(props.toString().contains(value));}
}
