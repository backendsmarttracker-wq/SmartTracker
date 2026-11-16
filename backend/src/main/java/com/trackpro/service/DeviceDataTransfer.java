package com.trackpro.service;
import com.trackpro.model.DeviceEntity;
import com.trackpro.model.OrganisationEntity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Preserve raw history while establishing a fresh, atomic operational boundary for its next account. */
@Service
public class DeviceDataTransfer {
    private final NamedParameterJdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private org.springframework.context.ApplicationEventPublisher events;
    public DeviceDataTransfer(NamedParameterJdbcTemplate jdbc){this.jdbc=jdbc;}
    DeviceDataTransfer(NamedParameterJdbcTemplate jdbc,org.springframework.context.ApplicationEventPublisher events){this.jdbc=jdbc;this.events=events;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void prepare(DeviceEntity device,OrganisationEntity target){
        if(device.getOrganisation()!=null&&device.getOrganisation().getId().equals(target.getId()))return;
        jdbc.queryForList("SELECT id FROM devices WHERE id=:id FOR UPDATE",Map.of("id",device.getId()),UUID.class);
        Instant boundary=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        device.setDataVisibleFrom(boundary);
        jdbc.update("UPDATE trips SET status='COMPLETED',ended_at=:boundary,stationary_since=NULL WHERE device_id=:id AND status='IN_PROGRESS'",Map.of("boundary",Timestamp.from(boundary),"id",device.getId()));
        jdbc.update("DELETE FROM alert_rule_state WHERE device_id=:id",Map.of("id",device.getId()));
        // Live caches and correlations outside the database are cleared only after this transfer commits.
        if(events!=null)events.publishEvent(new DeviceTransferred(device.getId(),device.getSimNumber(),boundary));
    }
}
