package com.trackpro.service;

import com.trackpro.model.DeviceEntity;
import com.trackpro.model.OrganisationEntity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class DeviceDataTransferTest {
    JdbcTemplate jdbc;
    DeviceDataTransfer transfers;
    TransactionTemplate transaction;
    DeviceEntity device;
    OrganisationEntity current;
    @BeforeEach void setup(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:transfer_"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
        transfers=new DeviceDataTransfer(new NamedParameterJdbcTemplate(jdbc));
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,archived_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE trips(id UUID PRIMARY KEY,device_id UUID,status VARCHAR(32),ended_at TIMESTAMP,stationary_since TIMESTAMP)");
        jdbc.execute("CREATE TABLE alert_rule_state(device_id UUID)");
        device=new DeviceEntity();device.setId(UUID.randomUUID());current=new OrganisationEntity();current.setId(UUID.randomUUID());device.setOrganisation(current);
        jdbc.update("INSERT INTO devices VALUES(?)",device.getId());
        jdbc.update("INSERT INTO trips VALUES(?,?,?,NULL,?)",UUID.randomUUID(),device.getId(),"IN_PROGRESS",Timestamp.from(Instant.now().minusSeconds(20)));
        jdbc.update("INSERT INTO alert_rule_state VALUES(?)",device.getId());
    }
    @Test void changedAccountClosesOldTripAndClearsRuleStateAtomically(){
        var next=new OrganisationEntity();next.setId(UUID.randomUUID());
        transaction.executeWithoutResult(status->transfers.prepare(device,next));
        assertNotNull(device.getDataVisibleFrom());
        assertEquals("COMPLETED",jdbc.queryForObject("SELECT status FROM trips",String.class));
        assertEquals(device.getDataVisibleFrom(),jdbc.queryForObject("SELECT ended_at FROM trips",Timestamp.class).toInstant());
        assertNull(jdbc.queryForObject("SELECT stationary_since FROM trips",Timestamp.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM alert_rule_state",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM trips",Integer.class));
    }
    @Test void sameAccountPreservesExistingBoundaryAndOpenJourney(){
        var existing=Instant.now().minusSeconds(3600);device.setDataVisibleFrom(existing);
        transaction.executeWithoutResult(status->transfers.prepare(device,current));
        assertEquals(existing,device.getDataVisibleFrom());
        assertEquals("IN_PROGRESS",jdbc.queryForObject("SELECT status FROM trips",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM alert_rule_state",Integer.class));
    }
    @Test void failedTransferRollsBackTripAndRuleChanges(){
        var next=new OrganisationEntity();next.setId(UUID.randomUUID());
        transaction.executeWithoutResult(status->{transfers.prepare(device,next);status.setRollbackOnly();});
        assertEquals("IN_PROGRESS",jdbc.queryForObject("SELECT status FROM trips",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM alert_rule_state",Integer.class));
    }
}
