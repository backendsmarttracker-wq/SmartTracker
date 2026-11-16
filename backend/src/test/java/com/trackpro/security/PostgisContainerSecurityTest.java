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
            var flyway=Flyway.configure().dataSource(base+"smarttracker","smarttracker_migrator",passwords.get("smarttracker_migrator"))
                    .configuration(Map.of("flyway.postgresql.transactional.lock","false")).locations("classpath:db/migration").load();
            flyway.migrate();assertTrue(flyway.validateWithResult().validationSuccessful);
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
            }
            try(var reporting=DriverManager.getConnection(base+"smarttracker","smarttracker_reporting",passwords.get("smarttracker_reporting"));var statement=reporting.createStatement()){
                assertTrue(statement.executeQuery("SELECT count(*) FROM reporting.devices").next());
                assertThrows(SQLException.class,()->statement.executeQuery("SELECT password_hash FROM public.users"));
                assertThrows(SQLException.class,()->statement.executeQuery("SELECT token_hash FROM public.refresh_tokens"));
            }
            assertThrows(SQLException.class,()->{try(var forbidden=DriverManager.getConnection(base+"smarttracker_traccar","smarttracker_app",passwords.get("smarttracker_app"))){};});
            assertThrows(SQLException.class,()->{try(var forbidden=DriverManager.getConnection(base+"smarttracker","smarttracker_traccar",passwords.get("smarttracker_traccar"))){};});
        }
    }
}
