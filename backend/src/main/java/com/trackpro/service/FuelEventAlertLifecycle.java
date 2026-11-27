package com.trackpro.service;

import com.trackpro.model.FuelDetection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** Preserve the original alert as audit evidence while withdrawing queued claims that are no longer confirmed. */
@Service
public class FuelEventAlertLifecycle {
    private final JdbcTemplate jdbc;
    public FuelEventAlertLifecycle(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void synchronize(FuelDetection event){
        if("CONFIRMED".equals(event.status)){
            jdbc.update("UPDATE device_alerts SET message=REPLACE(message,'[Fuel event retracted] ','') WHERE fuel_event_id=?",event.id);
            return;
        }
        jdbc.update("UPDATE device_alerts SET acknowledged=true,ack_at=CURRENT_TIMESTAMP,message=CASE WHEN message LIKE '[Fuel event retracted] %' THEN message ELSE '[Fuel event retracted] '||message END WHERE fuel_event_id=?",event.id);
        for(String table:new String[]{"alert_email_deliveries","alert_rule_email_deliveries"})
            jdbc.update("UPDATE "+table+" SET status='SKIPPED',last_error='Fuel evidence is no longer confirmed',updated_at=CURRENT_TIMESTAMP WHERE status IN ('PENDING','RETRY') AND alert_id IN (SELECT id FROM device_alerts WHERE fuel_event_id=?)",event.id);
    }
}
