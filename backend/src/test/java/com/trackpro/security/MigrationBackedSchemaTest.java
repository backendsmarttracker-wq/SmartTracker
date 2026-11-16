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
    @Test void v53FuelIdentityIsUniquePerDeviceAndV54QueueRejectsUnknownStates(){
        UUID device=UUID.randomUUID();jdbc.update("INSERT INTO devices(id,imei,name) VALUES(?,?,?)",device,"53"+String.format("%013d",Math.floorMod(device.getMostSignificantBits(),10000000000000L)),"Migration fixture");
        jdbc.update("INSERT INTO fuel_readings(id,device_id,event_time,ingest_key) VALUES(?,?,CURRENT_TIMESTAMP,'k1')",UUID.randomUUID(),device);
        jdbc.update("INSERT INTO fuel_readings(id,device_id,event_time) VALUES(?,?,CURRENT_TIMESTAMP)",UUID.randomUUID(),device);
        jdbc.update("INSERT INTO fuel_readings(id,device_id,event_time) VALUES(?,?,CURRENT_TIMESTAMP)",UUID.randomUUID(),device);
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO fuel_readings(id,device_id,event_time,ingest_key) VALUES(?,?,CURRENT_TIMESTAMP,'k1')",UUID.randomUUID(),device));
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO telemetry_rejections(device_id,reason,rejected_count,first_rejected_at,last_rejected_at) VALUES(?,'CLOCK_AHEAD',0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",device));
        UUID event=UUID.randomUUID();jdbc.update("INSERT INTO telemetry_events(id,device_id,event_time) VALUES(?,?,CURRENT_TIMESTAMP)",event,device);
        assertThrows(DataAccessException.class,()->jdbc.update("INSERT INTO telemetry_alert_jobs(event_id,device_id,received_at,event_time,status) VALUES(?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'DONE')",event,device));
        jdbc.update("INSERT INTO telemetry_alert_jobs(event_id,device_id,received_at,event_time,status) VALUES(?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'PENDING')",event,device);
        jdbc.update("DELETE FROM telemetry_events WHERE id=?",event);
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM telemetry_alert_jobs WHERE event_id=?",Integer.class,event));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname IN ('idx_telemetry_device_alert_order','idx_telemetry_alert_jobs')",Integer.class));
    }
}
