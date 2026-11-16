package com.trackpro.config;

import com.trackpro.security.SigningKeys;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** Runs after config loading and before any database, broker or listener is created. */
public final class SecurityEnvironmentValidator implements EnvironmentPostProcessor, Ordered {
    @Override public int getOrder(){return Ordered.LOWEST_PRECEDENCE;}
    @Override public void postProcessEnvironment(ConfigurableEnvironment env,SpringApplication app){
        Set<String> profiles=Set.of(env.getActiveProfiles());
        boolean prod=profiles.contains("prod"),preview=profiles.contains("local-preview");
        if(prod&&(preview||profiles.contains("dev")||profiles.contains("test")))
            throw new IllegalStateException("prod cannot be combined with local-preview, dev or test");
        if(profiles.contains(com.trackpro.bootstrap.MigrationCommand.PROFILE)){validateMigrationOnly(env,prod);return;}
        if(preview){
            if(!get(env,"spring.datasource.url").startsWith("jdbc:h2:")||!get(env,"server.address").equals("127.0.0.1"))
                throw new IllegalStateException("local-preview requires H2 and a loopback server.address");
            if(get(env,"trackpro.security.jwt.secret").isBlank()){
                byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);
                env.getPropertySources().addFirst(new MapPropertySource("local-preview-ephemeral-key",Map.of("TRACKPRO_JWT_SECRET",Base64.getEncoder().encodeToString(bytes))));
            }
        }
        SigningKeys.decode(get(env,"trackpro.security.jwt.secret"),"TRACKPRO_JWT_SECRET");
        String kid=get(env,"trackpro.security.jwt.key-id");
        if(!kid.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalStateException("TRACKPRO_JWT_KEY_ID must be a nonempty key identifier");
        try {
            var previous=org.springframework.boot.context.properties.bind.Binder.get(env)
                    .bind("trackpro.security.jwt.previous-keys",org.springframework.boot.context.properties.bind.Bindable.mapOf(String.class,String.class)).orElse(Map.of());
            previous.forEach((id,value)->{
                if(id.equals(kid)||!id.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalStateException("Previous JWT key IDs must be distinct valid identifiers");
                SigningKeys.decode(value,"previous JWT verification key");
            });
        }catch(org.springframework.boot.context.properties.bind.BindException malformed){throw new IllegalStateException("Invalid previous JWT verification key configuration");}
        if(!preview&&enabled(env,"trackpro.bootstrap.admin.enabled"))
            throw new IllegalStateException("Automatic owner bootstrap is disabled; use create-owner --email --password-stdin");
        if(!prod)return;
        new AllowedOrigins(env);
        required(env,"spring.datasource.url","TRACKPRO_DB_URL");
        required(env,"spring.datasource.username","TRACKPRO_DB_USER");
        required(env,"spring.datasource.password","TRACKPRO_DB_PASSWORD");
        // The API needs migration credentials only when it is explicitly allowed to migrate at startup.
        if(enabled(env,"spring.flyway.enabled")){
            required(env,"spring.flyway.user","TRACKPRO_DB_MIGRATION_USER");
            required(env,"spring.flyway.password","TRACKPRO_DB_MIGRATION_PASSWORD");
        }
        if(get(env,"spring.datasource.username").equalsIgnoreCase("postgres")||get(env,"spring.datasource.username").equalsIgnoreCase(get(env,"spring.flyway.user")))
            throw new IllegalStateException("TRACKPRO_DB_USER must be a separate non-superuser application role");
        required(env,"spring.data.redis.password","TRACKPRO_REDIS_PASSWORD");
        if(enabled(env,"trackpro.telemetry.mqtt.enabled")){
            required(env,"trackpro.telemetry.mqtt.username","TRACKPRO_MQTT_USER");
            required(env,"trackpro.telemetry.mqtt.password","TRACKPRO_MQTT_PASS");
        }
        if(enabled(env,"trackpro.dashcam.streaming.enabled")){
            required(env,"trackpro.dashcam.streaming.username","TRACKPRO_TRACCAR_USER");
            required(env,"trackpro.dashcam.streaming.password","TRACKPRO_TRACCAR_PASSWORD");
        }
        String provider=get(env,"trackpro.sms.provider");
        if(!provider.equals("none")){
            if(provider.equals("termii"))required(env,"trackpro.sms.termii.api-key","TERMII_API_KEY");
            else if(provider.equals("africastalking")){
                required(env,"trackpro.sms.africastalking.api-key","AT_API_KEY");
                required(env,"trackpro.sms.africastalking.username","AT_USERNAME");
            }else throw new IllegalStateException("SMS_PROVIDER must be termii, africastalking or none");
            required(env,"trackpro.sms.webhook.shared-secret","SMS_WEBHOOK_SECRET");
        }
        if(enabled(env,"trackpro.crm.email.enabled")){
            required(env,"trackpro.crm.email.api-key","RESEND_API_KEY");
            required(env,"trackpro.crm.email.webhook-secret","RESEND_WEBHOOK_SECRET");
        }
    }
    /** migrate command: only the database URL and the migration identity; no JWT, broker or provider secrets. */
    private static void validateMigrationOnly(ConfigurableEnvironment env,boolean prod){
        if(!get(env,"spring.flyway.url").isEmpty())required(env,"spring.flyway.url","TRACKPRO_DB_URL");
        else required(env,"spring.datasource.url","TRACKPRO_DB_URL");
        required(env,"spring.flyway.user","TRACKPRO_DB_MIGRATION_USER");
        if(prod){
            required(env,"spring.flyway.password","TRACKPRO_DB_MIGRATION_PASSWORD");
            if(get(env,"spring.flyway.user").equalsIgnoreCase("postgres"))
                throw new IllegalStateException("TRACKPRO_DB_MIGRATION_USER must be the dedicated migration role, not the superuser");
        }
    }
    private static boolean enabled(ConfigurableEnvironment env,String name){return "true".equalsIgnoreCase(get(env,name));}
    private static String get(ConfigurableEnvironment env,String name){
        try {return Optional.ofNullable(env.getProperty(name)).orElse("").trim();}
        catch(IllegalArgumentException unresolved){return "";}
    }
    private static void required(ConfigurableEnvironment env,String name,String variable){
        String value=get(env,name);
        if(value.isBlank()||value.contains("${")||value.startsWith("<")||value.toLowerCase(Locale.ROOT).matches(".*(change.me|placeholder|set.in.server).*"))
            throw new IllegalStateException("Missing or placeholder production variable: "+variable);
    }
}
