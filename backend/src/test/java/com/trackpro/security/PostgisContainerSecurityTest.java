package com.trackpro.security;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.*;
import static org.junit.jupiter.api.Assertions.*;

/** Only an explicitly enabled disposable container; application environment is never read. */
@EnabledIfEnvironmentVariable(named="SMARTTRACKER_TESTCONTAINERS",matches="true")
class PostgisContainerSecurityTest {
    @Test void migrationsAndLeastPrivilegeRolesWorkOnFreshPostgis()throws Exception {
        var image=DockerImageName.parse("postgis/postgis:15-3.4").asCompatibleSubstituteFor("postgres");
        try(var db=new PostgreSQLContainer(image).withDatabaseName("smarttracker_security_test").withUsername("smarttracker_test").withPassword(UUID.randomUUID().toString())){
            db.start();assertTrue(Set.of("localhost","127.0.0.1").contains(db.getHost()),"Disposable test database must be loopback");
            db.copyFileToContainer(MountableFile.forHostPath(Path.of("deploy/security/01-bootstrap-roles.sql").toAbsolutePath()),"/tmp/bootstrap-roles.sql");
            db.copyFileToContainer(MountableFile.forHostPath(Path.of("deploy/security/02-application-grants.sql").toAbsolutePath()),"/tmp/application-grants.sql");
            for(int repeat=0;repeat<2;repeat++){
                var bootstrap=db.execInContainer("psql","-U",db.getUsername(),"-d","postgres","-v","smarttracker_new_cluster=1","-f","/tmp/bootstrap-roles.sql");
                assertEquals(0,bootstrap.getExitCode(),"New-cluster bootstrap must succeed idempotently");
            }
            String base="jdbc:postgresql://"+db.getHost()+":"+db.getMappedPort(5432)+"/";
            var passwords=new HashMap<String,String>();
            try(var admin=DriverManager.getConnection(base+"postgres",db.getUsername(),db.getPassword());var statement=admin.createStatement()){
                for(String role:List.of("smarttracker_migrator","smarttracker_app","smarttracker_reporting","smarttracker_traccar")){
                    String password=UUID.randomUUID().toString();passwords.put(role,password);
                    // Generated ASCII-only fixture values. Never logged or asserted as values.
                    statement.execute("ALTER ROLE "+role+" PASSWORD '"+password+"'");
                }
            }
            // Release path: the one-shot `migrate` command as the migration identity, in prod mode.
            var wrong=migrationEnvironment(base,"smarttracker_migrator",UUID.randomUUID().toString());
            assertEquals(com.trackpro.bootstrap.MigrationCommand.FAILED,com.trackpro.bootstrap.MigrationCommand.run(new String[]{"migrate"},wrong),"Bad migration credentials must exit non-zero");
            for(int repeat=0;repeat<2;repeat++){
                var env=migrationEnvironment(base,"smarttracker_migrator",passwords.get("smarttracker_migrator"));
                assertEquals(com.trackpro.bootstrap.MigrationCommand.OK,com.trackpro.bootstrap.MigrationCommand.run(new String[]{"migrate"},env),"migrate command must succeed idempotently");
            }
            var flyway=Flyway.configure().dataSource(base+"smarttracker","smarttracker_migrator",passwords.get("smarttracker_migrator"))
                    .configuration(Map.of("flyway.postgresql.transactional.lock","false")).locations("classpath:db/migration").load();
            assertEquals(0,flyway.info().pending().length);assertTrue(flyway.validateWithResult().validationSuccessful);
            // The application identity cannot run migrations.
            var asApp=migrationEnvironment(base,"smarttracker_app",passwords.get("smarttracker_app"));
            try(var admin=DriverManager.getConnection(base+"smarttracker",db.getUsername(),db.getPassword());var statement=admin.createStatement()){
                var brin=statement.executeQuery("SELECT indisvalid FROM pg_index WHERE indexrelid='public.idx_telemetry_event_time_brin'::regclass");assertTrue(brin.next());assertTrue(brin.getBoolean(1));
            }
            for(int repeat=0;repeat<2;repeat++){
                var grants=db.execInContainer("psql","-U","smarttracker_migrator","-d","smarttracker","-f","/tmp/application-grants.sql");
                assertEquals(0,grants.getExitCode(),"Application grants must succeed idempotently");
            }
            try(var app=DriverManager.getConnection(base+"smarttracker","smarttracker_app",passwords.get("smarttracker_app"));var statement=app.createStatement()){
                var roles=statement.executeQuery("SELECT rolsuper,rolcreatedb,rolcreaterole,rolbypassrls FROM pg_roles WHERE rolname=current_user");assertTrue(roles.next());for(int column=1;column<=4;column++)assertFalse(roles.getBoolean(column));
                assertThrows(SQLException.class,()->statement.execute("CREATE TABLE forbidden_application_ddl(id INTEGER)"));
                assertThrows(SQLException.class,()->statement.execute("UPDATE flyway_schema_history SET success=false WHERE 1=0"));
                statement.executeUpdate("INSERT INTO security_audit_events(id,event_type,occurred_at,details) VALUES('"+UUID.randomUUID()+"','ROLE_TEST',CURRENT_TIMESTAMP,'{}')");
                assertThrows(SQLException.class,()->statement.execute("UPDATE security_audit_events SET details='changed' WHERE event_type='ROLE_TEST'"));
                assertThrows(SQLException.class,()->statement.execute("DELETE FROM security_audit_events WHERE event_type='ROLE_TEST'"));
                assertThrows(SQLException.class,()->statement.execute("UPDATE spatial_ref_sys SET srtext=srtext WHERE 1=0"));
                var receipts=statement.executeQuery("SELECT count(*) FROM webhook_receipts");assertTrue(receipts.next());
                // D6: audit/ledger tables are not deletable by the API; reviewed delete paths still work.
                for(String table:List.of("fleet_ai_action_audits","sms_audit_log","licence_operations","device_command_attempts","webhook_receipts","report_delivery_runs","refresh_tokens","licence_slots"))
                    assertThrows(SQLException.class,()->statement.execute("DELETE FROM "+table+" WHERE 1=0"),table+" must not be deletable by the API");
                for(String table:List.of("alert_rule_state","telemetry_events","telemetry_alert_jobs","devices","device_user_assignments","users","user_roles","fleet_records","geofences","alert_notification_setting_vehicles"))
                    statement.execute("DELETE FROM "+table+" WHERE 1=0");
                // Retention batch statement is valid SQL and permitted for the API identity.
                try(var retention=app.prepareStatement(com.trackpro.retention.TelemetryRetentionJob.DELETE_BATCH)){
                    retention.setTimestamp(1,Timestamp.valueOf("2000-01-01 00:00:00"));retention.setInt(2,10);assertEquals(0,retention.executeUpdate());
                }
            }
            // Future tables created by the migration owner get no DELETE by default.
            try(var owner=DriverManager.getConnection(base+"smarttracker","smarttracker_migrator",passwords.get("smarttracker_migrator"));var statement=owner.createStatement()){
                statement.execute("CREATE TABLE future_default_privilege_probe(id INTEGER)");
            }
            try(var app=DriverManager.getConnection(base+"smarttracker","smarttracker_app",passwords.get("smarttracker_app"));var statement=app.createStatement()){
                statement.execute("INSERT INTO future_default_privilege_probe VALUES(1)");
                statement.execute("UPDATE future_default_privilege_probe SET id=2");
                assertThrows(SQLException.class,()->statement.execute("DELETE FROM future_default_privilege_probe"));
            }
            try(var owner=DriverManager.getConnection(base+"smarttracker","smarttracker_migrator",passwords.get("smarttracker_migrator"));var statement=owner.createStatement()){
                statement.execute("DROP TABLE future_default_privilege_probe");
            }
            assertEquals(com.trackpro.bootstrap.MigrationCommand.FAILED,com.trackpro.bootstrap.MigrationCommand.run(new String[]{"migrate"},asApp),"The API identity must not be able to migrate");
            try(var reporting=DriverManager.getConnection(base+"smarttracker","smarttracker_reporting",passwords.get("smarttracker_reporting"));var statement=reporting.createStatement()){
                assertTrue(statement.executeQuery("SELECT count(*) FROM reporting.devices").next());
                assertThrows(SQLException.class,()->statement.executeQuery("SELECT password_hash FROM public.users"));
                assertThrows(SQLException.class,()->statement.executeQuery("SELECT token_hash FROM public.refresh_tokens"));
            }
            assertThrows(SQLException.class,()->{try(var forbidden=DriverManager.getConnection(base+"smarttracker_traccar","smarttracker_app",passwords.get("smarttracker_app"))){};});
            assertThrows(SQLException.class,()->{try(var forbidden=DriverManager.getConnection(base+"smarttracker","smarttracker_traccar",passwords.get("smarttracker_traccar"))){};});
        }
    }
    private static org.springframework.mock.env.MockEnvironment migrationEnvironment(String base,String user,String password){
        var env=new org.springframework.mock.env.MockEnvironment();env.setActiveProfiles("prod");
        env.setProperty("spring.flyway.url",base+"smarttracker");env.setProperty("spring.flyway.user",user);env.setProperty("spring.flyway.password",password);
        env.setProperty("spring.flyway.postgresql.transactional-lock","false");
        return env;
    }
}
