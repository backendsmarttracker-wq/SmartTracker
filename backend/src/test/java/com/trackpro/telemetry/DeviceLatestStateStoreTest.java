package com.trackpro.telemetry;

import static org.junit.jupiter.api.Assertions.*;

import com.trackpro.model.DeviceEntity;
import com.trackpro.model.TelemetryEvent;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The maintained row must always equal the newest report by (event_time, received_at, id), whatever the arrival order. */
class DeviceLatestStateStoreTest {
    private JdbcTemplate jdbc;private DeviceLatestStateStore store;private DeviceEntity device;
    @BeforeEach void schema(){
        var source=new DriverManagerDataSource("jdbc:h2:mem:latest-"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);store=new DeviceLatestStateStore(new NamedParameterJdbcTemplate(source));
        jdbc.execute("CREATE TABLE device_latest_state(device_id UUID PRIMARY KEY,event_id UUID NOT NULL,event_time TIMESTAMP NOT NULL,received_at TIMESTAMP NOT NULL,latitude DOUBLE,longitude DOUBLE,speed_kph DOUBLE,heading_deg DOUBLE,satellites INT,ignition BOOLEAN,voltage_mv INT,gps_fix BOOLEAN)");
        device=new DeviceEntity();device.setId(UUID.randomUUID());
    }
    TelemetryEvent event(String eventTime,String receivedAt,double speed,UUID id){
        var event=new TelemetryEvent();event.setDevice(device);event.setEventTime(Instant.parse(eventTime));event.setReceivedAt(Instant.parse(receivedAt));event.setSpeedKph(speed);
        try{var field=TelemetryEvent.class.getDeclaredField("id");field.setAccessible(true);field.set(event,id);}catch(ReflectiveOperationException e){throw new AssertionError(e);}
        return event;
    }
    double speed(){return jdbc.queryForObject("SELECT speed_kph FROM device_latest_state WHERE device_id=?",Double.class,device.getId());}

    @Test void firstReportCreatesTheRowAndNewerReportsReplaceIt(){
        store.record(event("2026-11-16T10:00:00Z","2026-11-16T10:00:01Z",10,UUID.randomUUID()));
        assertEquals(10,speed());
        store.record(event("2026-11-16T10:00:10Z","2026-11-16T10:00:11Z",20,UUID.randomUUID()));
        assertEquals(20,speed());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM device_latest_state",Integer.class));
    }
    @Test void lateBufferedReportsNeverReplaceANewerCapture(){
        store.record(event("2026-11-16T10:00:10Z","2026-11-16T10:00:11Z",20,UUID.randomUUID()));
        store.record(event("2026-11-16T09:00:00Z","2026-11-16T10:05:00Z",99,UUID.randomUUID()));
        assertEquals(20,speed(),"A buffered sample captured earlier must not become the latest state even if it arrives later");
    }
    @Test void equalCaptureTimesFollowReceiptThenIdOrdering(){
        UUID low=new UUID(0,1),high=new UUID(0,2);
        store.record(event("2026-11-16T10:00:00Z","2026-11-16T10:00:05Z",1,high));
        store.record(event("2026-11-16T10:00:00Z","2026-11-16T10:00:04Z",2,low));
        assertEquals(1,speed(),"Earlier receipt at the same capture time loses");
        store.record(event("2026-11-16T10:00:00Z","2026-11-16T10:00:05Z",3,low));
        assertEquals(1,speed(),"Same capture and receipt time: the higher id wins, as in the history query");
        store.record(event("2026-11-16T10:00:00Z","2026-11-16T10:00:06Z",4,low));
        assertEquals(4,speed());
    }
}
