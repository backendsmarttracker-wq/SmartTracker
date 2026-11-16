package com.trackpro.security;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

/** CI's explicitly named disposable PostGIS database only. Never uses application deployment credentials. */
@SpringBootTest @ActiveProfiles({"test","migration-test"})
@EnabledIfEnvironmentVariable(named="SMARTTRACKER_SECURITY_TEST_JDBC_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/smarttracker_security_test")
class MigrationBackedSchemaTest {
    @Autowired JdbcTemplate jdbc;
    UUID account(){var id=UUID.randomUUID();jdbc.update("INSERT INTO organisations(id,name,slug,plan,status,admin_email,vehicle_limit) VALUES(?,?,?,'Basic + AI','Active','fixture@example.test',10)",id,"Migration fixture","migration-"+id);return id;}
    @Test void fullFlywaySchemaMustValidateAgainstTheApplicationMappings(){
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success=false",Integer.class));
        assertTrue(jdbc.queryForObject("SELECT PostGIS_Version()",String.class).length()>0);
    }
    @Test void v33SecurityAuditCannotBeChangedOrDeleted(){
        var id=UUID.randomUUID();jdbc.update("INSERT INTO security_audit_events(id,event_type,occurred_at,details) VALUES(?,'MIGRATION_FIXTURE',CURRENT_TIMESTAMP,'{}')",id);
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE security_audit_events SET details='changed' WHERE id=?",id));
        assertThrows(DataAccessException.class,()->jdbc.update("DELETE FROM security_audit_events WHERE id=?",id));
    }
    @Test void v37RejectsAParentCycle(){
        var parent=account();var child=account();jdbc.update("UPDATE organisations SET parent_id=? WHERE id=?",parent,child);
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE organisations SET parent_id=? WHERE id=?",child,parent));
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE organisations SET parent_id=id WHERE id=?",parent));
    }
    @Test void v39ProtectsTheDefaultFleetIdentity(){
        UUID id=jdbc.queryForObject("SELECT id FROM organisations WHERE platform_default=true",UUID.class);
        assertNotNull(id);assertThrows(DataAccessException.class,()->jdbc.update("DELETE FROM organisations WHERE id=?",id));
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE organisations SET status='Suspended' WHERE id=?",id));
        assertThrows(DataAccessException.class,()->jdbc.update("UPDATE organisations SET name='Changed fixture' WHERE id=?",id));
    }
    @Test void v40RejectsUnknownPlansInvalidTermsAndIncompleteAssignedSeats(){
        UUID actor=UUID.randomUUID(),account=account(),pack=UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,email,password_hash,display_name) VALUES(?,?,'not-a-login-hash','Migration fixture')",actor,"migration-"+actor+"@example.test");
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,created_by) VALUES(?,?,'UNSUPPORTED',86400,?)",UUID.randomUUID(),account,actor));
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,created_by) VALUES(?,?,'BASIC_AI',1,?)",UUID.randomUUID(),account,actor));
        jdbc.update("INSERT INTO licence_packs(id,organisation_id,plan,duration_seconds,created_by) VALUES(?,?,'BASIC_AI',86400,?)",pack,account,actor);
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,remaining_seconds,expires_at) VALUES(?,?,?,86400,CURRENT_TIMESTAMP)",UUID.randomUUID(),pack,pack));
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO licence_slots(id,pack_id,mint_pack_id,remaining_seconds) VALUES(?,?,?,-1)",UUID.randomUUID(),pack,pack));
    }
    @Test void v52EnforcesLifecycleBoundsAndClearsDeletedApproval(){
        var account=account();UUID actor=UUID.randomUUID();jdbc.update("INSERT INTO users(id,email,password_hash,display_name) VALUES(?,?,'not-a-login-hash','Migration fixture')",actor,"migration-"+actor+"@example.test");
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,authorised_by,token_version,updated_at) VALUES(?,31,true,1,?,0,CURRENT_TIMESTAMP)",account,actor));
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,authorised_by,token_version,updated_at) VALUES(?,0,true,61,?,0,CURRENT_TIMESTAMP)",account,actor));
        jdbc.update("INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,authorised_by,token_version,updated_at) VALUES(?,2,true,1,?,0,CURRENT_TIMESTAMP)",account,actor);
        jdbc.update("DELETE FROM users WHERE id=?",actor);
        assertNull(jdbc.queryForObject("SELECT authorised_by FROM licence_policies WHERE organisation_id=?",UUID.class,account));
        assertEquals(2,jdbc.queryForObject("SELECT grace_days FROM licence_policies WHERE organisation_id=?",Integer.class,account));
    }
    @Test void v57StoresLicenceInstantsIndependentlyOfTheSessionZone(){
        for(String column:java.util.List.of("licence_packs.created_at","licence_slots.expires_at","licence_slots.assigned_at","licence_slots.auto_renew_attempted_at","licence_policies.updated_at","licence_operations.created_at")){
            var parts=column.split("[.]");
            assertEquals("timestamp with time zone",jdbc.queryForObject("SELECT data_type FROM information_schema.columns WHERE table_schema='public' AND table_name=? AND column_name=?",String.class,parts[0],parts[1]),column);
        }
        var account=account();UUID actor=UUID.randomUUID();jdbc.update("INSERT INTO users(id,email,password_hash,display_name) VALUES(?,?,'not-a-login-hash','Migration fixture')",actor,"migration-"+actor+"@example.test");
        var instant=java.time.Instant.parse("2026-10-25T01:30:00Z");
        jdbc.update("INSERT INTO licence_policies(organisation_id,grace_days,auto_renew,lead_days,authorised_by,token_version,updated_at) VALUES(?,0,false,0,?,0,?)",account,actor,instant.atOffset(java.time.ZoneOffset.UTC));
        // A different session zone changes rendering only, never the stored instant.
        String rendered=jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<String>)connection->{
            try(var zone=connection.createStatement()){zone.execute("SET TIME ZONE 'Europe/London'");}
            try(var read=connection.prepareStatement("SELECT to_char(updated_at AT TIME ZONE 'UTC','YYYY-MM-DD HH24:MI:SS') FROM licence_policies WHERE organisation_id=?")){
                read.setObject(1,account);try(var rows=read.executeQuery()){rows.next();return rows.getString(1);}
            }finally{try(var reset=connection.createStatement()){reset.execute("SET TIME ZONE 'UTC'");}}
        });
        assertEquals("2026-10-25 01:30:00",rendered);
    }
    @Test void v58KeepsIdentifiersUniqueAmongLiveDevicesOnlyAndArchivedHistoryIntact(){
        var account=account();String imei="35"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L));String mac="AA:BB:CC:"+String.format("%02X:%02X:%02X",(int)(Math.random()*255),(int)(Math.random()*255),(int)(Math.random()*255));
        UUID first=UUID.randomUUID(),second=UUID.randomUUID(),third=UUID.randomUUID();
        jdbc.update("INSERT INTO devices(id,organisation_id,imei,name,ble_mac_address) VALUES(?,?,?,'Archive fixture',?)",first,account,imei,mac);
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO devices(id,organisation_id,imei,name) VALUES(?,?,?,'Duplicate fixture')",UUID.randomUUID(),account,imei));
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO devices(id,organisation_id,imei,name,ble_mac_address) VALUES(?,?,?,'Duplicate fixture',?)",UUID.randomUUID(),account,imei+"9",mac.toLowerCase()));
        jdbc.update("INSERT INTO telemetry_events(id,device_id,event_time,received_at,alert_status,alert_attempts) VALUES(?,?,now(),now(),'SKIPPED',0)",UUID.randomUUID(),first);
        jdbc.update("UPDATE devices SET archived_at=now(),status='Archived' WHERE id=?",first);
        jdbc.update("INSERT INTO devices(id,organisation_id,imei,name,ble_mac_address) VALUES(?,?,?,'Replacement fixture',?)",second,account,imei,mac);
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO devices(id,organisation_id,imei,name) VALUES(?,?,?,'Second live fixture')",third,account,imei));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM devices WHERE imei=?",Integer.class,imei));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM telemetry_events WHERE device_id=?",Integer.class,first));
        assertEquals("timestamp with time zone",jdbc.queryForObject("SELECT data_type FROM information_schema.columns WHERE table_schema='public' AND table_name='devices' AND column_name='archived_at'",String.class));
    }
}
