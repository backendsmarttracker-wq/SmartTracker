package com.trackpro.bootstrap;

import java.io.*;
import java.security.SecureRandom;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class OwnerCommandStartupTest {
    @Test void commandStartsOnlyItsMinimalContextAndExitsAfterCreatingOwner(){
        verifyMinimalStartup(false);
    }
    @Test void privateInputStartsMinimalContextWithoutCredentialArguments(){
        verifyMinimalStartup(true);
    }
    private void verifyMinimalStartup(boolean privateInput){
        String url="jdbc:h2:mem:command_"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1";
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(url,"sa",""));
        jdbc.execute("CREATE TABLE roles(id UUID PRIMARY KEY,name VARCHAR(32) UNIQUE)");
        jdbc.execute("CREATE TABLE users(id UUID PRIMARY KEY,email VARCHAR(320) UNIQUE,password_hash VARCHAR(100),display_name VARCHAR(120),enabled BOOLEAN,created_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE user_roles(user_id UUID,role_id UUID,PRIMARY KEY(user_id,role_id))");
        jdbc.execute("CREATE TABLE security_audit_events(id UUID,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP,details VARCHAR(200))");
        byte[] key=new byte[32];new SecureRandom().nextBytes(key);
        var env=new MockEnvironment().withProperty("spring.datasource.url",url).withProperty("spring.datasource.username","sa").withProperty("spring.datasource.password","")
                .withProperty("spring.datasource.driver-class-name","org.h2.Driver").withProperty("spring.flyway.enabled","false")
                .withProperty("trackpro.security.jwt.secret",Base64.getEncoder().encodeToString(key)).withProperty("trackpro.security.jwt.key-id","command")
                .withProperty("trackpro.bootstrap.admin.enabled","false");
        var app=new SpringApplication(OwnerCommandConfiguration.class);app.setWebApplicationType(WebApplicationType.NONE);app.setEnvironment(env);app.setAdditionalProfiles("owner-command");
        InputStream original=System.in;
        try{
            System.setIn(new ByteArrayInputStream(((privateInput?"owner@example.test\r\n":"")+UUID.randomUUID()+"\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            String[] arguments=privateInput?new String[]{"create-owner","--credentials-stdin"}
                    :new String[]{"create-owner","--email=owner@example.test","--password-stdin"};
            try(var context=app.run(arguments)){
                assertTrue(context.getBeansOfType(com.trackpro.telemetry.TelemetryService.class).isEmpty());
                assertTrue(context.getBeansOfType(com.trackpro.service.AuthService.class).isEmpty());
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));
                assertEquals("owner@example.test",jdbc.queryForObject("SELECT email FROM users",String.class));
                String hash=jdbc.queryForObject("SELECT password_hash FROM users",String.class);
                assertTrue(hash.startsWith("$2"));
            }
        }finally{System.setIn(original);}
    }
    @Test void stdinIsBounded(){
        assertThrows(IllegalArgumentException.class,()->OwnerCommandConfiguration.readPassword(new ByteArrayInputStream(new byte[100])));
        assertThrows(IllegalArgumentException.class,()->OwnerCommandConfiguration.readEmail(new StringReader("x".repeat(321))));
    }
    @Test void rejectsMixedModesAndInlineCredentials(){
        for(String[] arguments:List.of(
                new String[]{"create-owner","--credentials-stdin","--email=owner@example.test"},
                new String[]{"create-owner","--credentials-stdin=value"},
                new String[]{"create-owner","--credentials-stdin","--password=value"},
                new String[]{"create-owner","--password-stdin"})){
            assertThrows(IllegalArgumentException.class,()->OwnerCommandConfiguration.validateArguments(new DefaultApplicationArguments(arguments)));
        }
    }
}
