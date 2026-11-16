package com.trackpro.config;

import java.util.*;
import java.security.SecureRandom;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.boot.SpringApplication;
import static org.junit.jupiter.api.Assertions.*;

class SecurityEnvironmentValidatorTest {
    static String fresh(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.getEncoder().encodeToString(bytes);}
    MockEnvironment base(){return new MockEnvironment().withProperty("trackpro.security.jwt.secret",fresh()).withProperty("trackpro.security.jwt.key-id","current");}
    MockEnvironment production(){
        var env=base();env.setActiveProfiles("prod");env.setProperty("TRACKPRO_ALLOWED_ORIGINS","https://smarttracker.cloud");
        Map.of("spring.datasource.url","jdbc:postgresql://invalid.local/test","spring.datasource.username","smarttracker_app","spring.datasource.password",fresh(),
                "spring.flyway.user","smarttracker_owner","spring.flyway.password",fresh(),"spring.data.redis.password",fresh(),"trackpro.sms.provider","none").forEach(env::setProperty);
        env.setProperty("spring.flyway.enabled","true");
        return env;
    }
    /** API without startup migration: the running service holds no migration identity. */
    MockEnvironment productionWithoutStartupMigration(){
        var env=production();env.setProperty("spring.flyway.enabled","false");
        return env;
    }
    /** migrate command: database URL plus migration identity only. */
    MockEnvironment migrationOnly(){
        var env=new MockEnvironment();env.setActiveProfiles("prod",com.trackpro.bootstrap.MigrationCommand.PROFILE);
        env.setProperty("spring.flyway.url","jdbc:postgresql://invalid.local/test");
        env.setProperty("spring.flyway.user","smarttracker_migrator");env.setProperty("spring.flyway.password",fresh());
        return env;
    }
    void validate(MockEnvironment env){new SecurityEnvironmentValidator().postProcessEnvironment(env,new SpringApplication());}
    @Test void completeProdConfigValidatesWithoutAnyConnection(){assertDoesNotThrow(()->validate(production()));}
    @Test void missingRequiredVariablesFailWithoutPrintingTheirValues(){
        for(String property:List.of("spring.datasource.url","spring.datasource.username","spring.datasource.password","spring.flyway.user","spring.flyway.password","spring.data.redis.password")){
            var env=production();String removed=env.getProperty(property);env.setProperty(property,"");
            var error=assertThrows(IllegalStateException.class,()->validate(env));assertFalse(error.getMessage().contains(removed));
        }
    }
    @Test void enabledProvidersRequireTheirCredentials(){
        var env=production();env.setProperty("trackpro.sms.provider","termii");assertThrows(IllegalStateException.class,()->validate(env));
        env.setProperty("trackpro.sms.termii.api-key",fresh());assertThrows(IllegalStateException.class,()->validate(env));
        env.setProperty("trackpro.sms.webhook.shared-secret",fresh());assertDoesNotThrow(()->validate(env));
        env.setProperty("trackpro.crm.email.enabled","true");assertThrows(IllegalStateException.class,()->validate(env));
        env.setProperty("trackpro.crm.email.api-key",fresh());assertThrows(IllegalStateException.class,()->validate(env));
        env.setProperty("trackpro.crm.email.webhook-secret",fresh());assertDoesNotThrow(()->validate(env));
    }
    @Test void otherEnabledIntegrationsRequireCredentials(){
        for(var setting:Map.of("trackpro.telemetry.mqtt.enabled","trackpro.telemetry.mqtt.username","trackpro.dashcam.streaming.enabled","trackpro.dashcam.streaming.username").entrySet()){
            var env=production();env.setProperty(setting.getKey(),"true");assertThrows(IllegalStateException.class,()->validate(env));
            env.setProperty(setting.getValue(),"service");assertThrows(IllegalStateException.class,()->validate(env));
        }
    }
    @Test void prodRejectsUnsafeProfilesAndBootstrap(){
        for(String profile:List.of("dev","test","local-preview")){var env=production();env.setActiveProfiles("prod",profile);assertThrows(IllegalStateException.class,()->validate(env));}
        var env=production();env.setProperty("trackpro.bootstrap.admin.enabled","true");assertThrows(IllegalStateException.class,()->validate(env));
    }
    @Test void appRoleCannotBePostgresOrMigrationOwner(){
        for(String role:List.of("postgres","smarttracker_owner")){var env=production();env.setProperty("spring.datasource.username",role);assertThrows(IllegalStateException.class,()->validate(env));}
    }
    @Test void previewCannotUsePostgresOrPublicBind(){
        var env=base();env.setActiveProfiles("local-preview");env.setProperty("spring.datasource.url","jdbc:postgresql://invalid.local/test");env.setProperty("server.address","127.0.0.1");assertThrows(IllegalStateException.class,()->validate(env));
        env.setProperty("spring.datasource.url","jdbc:h2:mem:test");env.setProperty("server.address","0.0.0.0");assertThrows(IllegalStateException.class,()->validate(env));
    }
    @Test void previewCanUseAnEphemeralKeyWithoutAStoredDefault(){
        var env=base();env.setActiveProfiles("local-preview");env.setProperty("spring.datasource.url","jdbc:h2:mem:test");env.setProperty("server.address","127.0.0.1");
        env.setProperty("trackpro.security.jwt.secret","${TRACKPRO_JWT_SECRET}");assertDoesNotThrow(()->validate(env));assertNotNull(env.getProperty("TRACKPRO_JWT_SECRET"));
    }
    @Test void apiWithoutStartupMigrationNeedsNoMigrationCredentials(){
        var env=productionWithoutStartupMigration();
        env.setProperty("spring.flyway.user","");env.setProperty("spring.flyway.password","");
        assertDoesNotThrow(()->validate(env));
        env.setProperty("spring.flyway.enabled","true");
        assertThrows(IllegalStateException.class,()->validate(env));
    }
    @Test void apiWithoutStartupMigrationStillRejectsSuperuserAppRole(){
        var env=productionWithoutStartupMigration();env.setProperty("spring.flyway.user","");env.setProperty("spring.datasource.username","postgres");
        assertThrows(IllegalStateException.class,()->validate(env));
    }
    @Test void migrationModeNeedsOnlyUrlAndMigrationIdentity(){
        assertDoesNotThrow(()->validate(migrationOnly()));
        var fallback=migrationOnly();fallback.setProperty("spring.flyway.url","");fallback.setProperty("spring.datasource.url","jdbc:postgresql://invalid.local/test");
        assertDoesNotThrow(()->validate(fallback));
    }
    @Test void migrationModeRejectsMissingOrUnsafeIdentity(){
        for(String property:List.of("spring.flyway.user","spring.flyway.password")){
            var env=migrationOnly();String removed=env.getProperty(property);env.setProperty(property,"");
            var error=assertThrows(IllegalStateException.class,()->validate(env));assertFalse(error.getMessage().contains(removed));
        }
        var noUrl=migrationOnly();noUrl.setProperty("spring.flyway.url","");assertThrows(IllegalStateException.class,()->validate(noUrl));
        var placeholder=migrationOnly();placeholder.setProperty("spring.flyway.password","${TRACKPRO_DB_MIGRATION_PASSWORD}");assertThrows(IllegalStateException.class,()->validate(placeholder));
        var superuser=migrationOnly();superuser.setProperty("spring.flyway.user","postgres");assertThrows(IllegalStateException.class,()->validate(superuser));
        var mixed=migrationOnly();mixed.setActiveProfiles("prod","dev",com.trackpro.bootstrap.MigrationCommand.PROFILE);assertThrows(IllegalStateException.class,()->validate(mixed));
    }
}
