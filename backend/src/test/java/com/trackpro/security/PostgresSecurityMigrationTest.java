package com.trackpro.security;

import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit disposable loopback CI database only. Never reads application/.env credentials. */
@EnabledIfEnvironmentVariable(named="SMARTTRACKER_SECURITY_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/smarttracker_security_test")
class PostgresSecurityMigrationTest {
    @Test void fleetSummaryGroupingAcceptsPostgresTimestampBindParameters() throws Exception {
        String url=System.getenv("SMARTTRACKER_SECURITY_TEST_JDBC_URL");
        Flyway.configure().dataSource(url,"postgres","").configuration(Map.of("flyway.postgresql.transactional.lock","false")).locations("classpath:db/migration").load().migrate();
        try(var connection=DriverManager.getConnection(url,"postgres","")){
            var scopes=org.mockito.Mockito.mock(DeviceScope.class);
            org.mockito.Mockito.when(scopes.resolve(org.mockito.ArgumentMatchers.<UUID>anyList())).thenReturn(new DeviceScope.Selection(UUID.randomUUID(),true,false,Set.of()));
            var jdbc=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection,true));
            var controller=new com.trackpro.controller.FleetDirectoryController(scopes,null,jdbc,null,null,null);
            for(String kind:List.of("vehicles","all")){
                var counts=controller.summary(new com.trackpro.controller.FleetDirectoryController.Filters(kind,null,null,null,null,null,null,List.of()));
                assertEquals(counts.get("total"),counts.get("online")+counts.get("offline")+counts.get("never"));
                assertEquals(counts.get("total"),counts.get("moving")+counts.get("idle")+counts.get("stopped")+counts.get("inactive"));
            }
        }
    }
    @Test void fullMigrationChainAndAppendOnlyAuditWorkOnPostgis()throws Exception {
        String url=System.getenv("SMARTTRACKER_SECURITY_TEST_JDBC_URL");
        var flyway=Flyway.configure().dataSource(url,"postgres","")
                .configuration(Map.of("flyway.postgresql.transactional.lock","false")).locations("classpath:db/migration").load();
        flyway.migrate();assertTrue(flyway.validateWithResult().validationSuccessful);
        try(var connection=DriverManager.getConnection(url,"postgres","");var statement=connection.createStatement()){
            assertEquals(0,flyway.info().pending().length,"Every resolved migration must be applied");
            var versions=statement.executeQuery("SELECT version FROM flyway_schema_history WHERE success=true ORDER BY installed_rank DESC LIMIT 1");assertTrue(versions.next());
            // The newest applied version must be the newest committed migration (not a hard-coded number).
            String newest=Arrays.stream(flyway.info().all()).map(m->m.getVersion()).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElseThrow().getVersion();
            assertEquals(newest,versions.getString(1));assertTrue(Integer.parseInt(newest)>=60);
            statement.executeUpdate("INSERT INTO security_audit_events(id,event_type,occurred_at,details) VALUES('"+UUID.randomUUID()+"','TEST',CURRENT_TIMESTAMP,'{}')");
            assertThrows(SQLException.class,()->statement.executeUpdate("UPDATE security_audit_events SET details='changed' WHERE event_type='TEST'"));
            assertThrows(SQLException.class,()->statement.executeUpdate("DELETE FROM security_audit_events WHERE event_type='TEST'"));
            var count=statement.executeQuery("SELECT count(*) FROM security_audit_events WHERE event_type='TEST'");assertTrue(count.next());assertEquals(1,count.getInt(1));
        }
    }
}
