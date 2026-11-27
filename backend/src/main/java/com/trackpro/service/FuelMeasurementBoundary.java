package com.trackpro.service;

import com.trackpro.model.DeviceEntity;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** A configuration change starts a new signal series while retaining old readings and ownership history. */
@Service
public class FuelMeasurementBoundary {
    private final JdbcTemplate jdbc;
    @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager entities;
    public FuelMeasurementBoundary(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void lock(DeviceEntity device){if(device.getId()!=null)entities.refresh(device,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);}
    public static Instant start(DeviceEntity device){
        Instant own=device.getDataVisibleFrom(),config=device.getFuelConfigurationAt();
        return own==null?(config==null?Instant.EPOCH:config):config==null||own.isAfter(config)?own:config;
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void changed(DeviceEntity device,Double previousCapacity,String previousCurve){
        if(!Objects.equals(previousCapacity,device.getTankCapacityLiters())||!Objects.equals(previousCurve,device.getFuelCalibrationJson()))reset(device);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void reset(DeviceEntity device){
        Instant at=Instant.now();device.setFuelConfigurationAt(at);
        if(device.getId()==null)return;
        jdbc.update("UPDATE fuel_sources SET effective_from=?,updated_at=CURRENT_TIMESTAMP WHERE sensor_id=?",Timestamp.from(at),device.getId());
        jdbc.update("UPDATE fuel_reconcile_jobs SET from_time=?,cursor_time=NULL,cursor_id=NULL,completed=false,last_error=NULL WHERE sensor_id=?",Timestamp.from(at),device.getId());
    }
}
