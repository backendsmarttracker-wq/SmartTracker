package com.trackpro.bootstrap;

import java.util.Map;
import org.flywaydb.core.Flyway;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/**
 * Minimal migration context: no component scan, datasource pool, web server, listeners or schedules.
 * Uses spring.flyway.url/user/password (TRACKPRO_DB_URL + TRACKPRO_DB_MIGRATION_USER/PASSWORD in prod).
 * Never runs clean or repair; validation failures (including checksum mismatches) stop the release.
 */
@Configuration(proxyBeanMethods=false)
@Profile(MigrationCommand.PROFILE)
public class MigrationCommandConfiguration {
    @Bean ApplicationRunner migrate(Environment environment){
        return args->{
            MigrationCommand.validateArguments(args.getSourceArgs());
            var flyway=flyway(environment);
            var result=flyway.migrate();
            if(!result.success)throw new IllegalStateException("Flyway reported an unsuccessful migration");
            var validation=flyway.validateWithResult();
            if(!validation.validationSuccessful)throw new IllegalStateException("Flyway validation failed after migration");
            System.out.println("Migration complete: "+result.migrationsExecuted+" applied; schema version "
                    +(flyway.info().current()==null?"none":flyway.info().current().getVersion()));
        };
    }

    static Flyway flyway(Environment environment){
        var settings=Binder.get(environment).bind("spring.flyway",Bindable.of(FlywayProperties.class)).orElseGet(FlywayProperties::new);
        String url=value(environment,"spring.flyway.url");
        if(url.isEmpty())url=value(environment,"spring.datasource.url");
        String user=value(environment,"spring.flyway.user"),password=value(environment,"spring.flyway.password");
        if(url.isEmpty()||user.isEmpty())throw new IllegalStateException("Migration requires TRACKPRO_DB_URL and TRACKPRO_DB_MIGRATION_USER");
        Boolean lock=settings.getPostgresql().getTransactionalLock();
        return Flyway.configure()
                .dataSource(url,user,password)
                .locations(settings.getLocations().toArray(String[]::new))
                .table(settings.getTable())
                .baselineOnMigrate(settings.isBaselineOnMigrate())
                .outOfOrder(settings.isOutOfOrder())
                .validateOnMigrate(true)
                .cleanDisabled(true)
                .configuration(Map.of("flyway.postgresql.transactional.lock",String.valueOf(lock==null||lock)))
                .load();
    }

    private static String value(Environment environment,String name){
        try{String value=environment.getProperty(name);return value==null?"":value.trim();}
        catch(IllegalArgumentException unresolved){return "";}
    }
}
