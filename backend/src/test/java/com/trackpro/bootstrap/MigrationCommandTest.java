package com.trackpro.bootstrap;

import java.io.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class MigrationCommandTest {
    @Test void acceptsOnlyTheBareCommand(){
        assertDoesNotThrow(()->MigrationCommand.validateArguments(new String[]{"migrate"}));
        for(String[] arguments:List.of(
                new String[]{},
                new String[]{"migrate","--spring.flyway.password=value"},
                new String[]{"migrate","--repair"},
                new String[]{"migrate","clean"},
                new String[]{"--spring.flyway.user=postgres","migrate"},
                new String[]{"create-owner"})){
            assertThrows(IllegalArgumentException.class,()->MigrationCommand.validateArguments(arguments));
        }
        assertThrows(IllegalArgumentException.class,()->MigrationCommand.validateArguments(null));
    }

    @Test void usageErrorsExitWithTwoBeforeAnyContextStarts(){
        assertEquals(MigrationCommand.USAGE,MigrationCommand.run(new String[]{"migrate","--spring.flyway.password=value"},new MockEnvironment()));
    }

    @Test void invalidConfigurationExitsNonZeroWithoutPrintingSecrets(){
        String secret=UUID.randomUUID().toString();
        var env=new MockEnvironment();env.setActiveProfiles("prod");
        env.setProperty("spring.flyway.url","jdbc:postgresql://invalid.local/test");
        env.setProperty("spring.flyway.user","smarttracker_migrator");
        // Missing password in prod is rejected by the environment validator before any connection.
        String err=captureErr(()->assertEquals(MigrationCommand.FAILED,MigrationCommand.run(new String[]{"migrate"},env)));
        assertTrue(err.contains("Migration failed"));
        var unreachable=new MockEnvironment();
        unreachable.setProperty("spring.flyway.url","jdbc:postgresql://127.0.0.1:1/smarttracker");
        unreachable.setProperty("spring.flyway.user","smarttracker_migrator");
        unreachable.setProperty("spring.flyway.password",secret);
        unreachable.setProperty("spring.flyway.connect-retries","0");
        err=captureErr(()->assertEquals(MigrationCommand.FAILED,MigrationCommand.run(new String[]{"migrate"},unreachable)));
        assertFalse(err.contains(secret));
    }

    @Test void flywayIsConfiguredFromTheMigrationIdentityWithCleanDisabled(){
        var env=new MockEnvironment();
        env.setProperty("spring.datasource.url","jdbc:postgresql://127.0.0.1:1/smarttracker");
        env.setProperty("spring.datasource.username","smarttracker_app");
        env.setProperty("spring.flyway.user","smarttracker_migrator");
        env.setProperty("spring.flyway.password","unused");
        env.setProperty("spring.flyway.postgresql.transactional-lock","false");
        var configuration=MigrationCommandConfiguration.flyway(env).getConfiguration();
        assertTrue(configuration.isCleanDisabled());
        assertTrue(configuration.isValidateOnMigrate());
        assertEquals("smarttracker_migrator",configuration.getUser());
        assertEquals("jdbc:postgresql://127.0.0.1:1/smarttracker",configuration.getUrl());
        assertEquals("classpath:db/migration",configuration.getLocations()[0].getDescriptor());
        var missing=new MockEnvironment();
        assertThrows(IllegalStateException.class,()->MigrationCommandConfiguration.flyway(missing));
    }

    private static String captureErr(Runnable action){
        var original=System.err;var buffer=new ByteArrayOutputStream();
        System.setErr(new PrintStream(buffer,true,java.nio.charset.StandardCharsets.UTF_8));
        try{action.run();}finally{System.setErr(original);}
        return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
