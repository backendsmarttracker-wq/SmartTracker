package com.trackpro;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.data.domain.PageRequest;
import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop"}) @ActiveProfiles("test")
class DeviceDataBoundaryTest {
    @Autowired DeviceRepository devices;@Autowired TelemetryEventRepository telemetry;@Autowired FuelReadingRepository fuel;
    @Autowired DashcamEventRepository cameras;@Autowired DeviceAlertRepository alerts;@Autowired TripRepository trips;
    @Autowired SmsAuditLogRepository messages;
    @Autowired LocationRepository locations;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Test void ormReadsHideEveryPriorAccountMeasurementWithoutDeletingItsRawHistory(){
        var now=Instant.now();var boundary=now.minusSeconds(60);var d=new DeviceEntity();d.setName("Transfer fixture");d.setImei("990000000000777");d.setDataVisibleFrom(boundary);d=devices.saveAndFlush(d);
        for(var at:List.of(now.minusSeconds(120),now.minusSeconds(30))){
            var event=new TelemetryEvent();event.setDevice(d);event.setEventTime(at);telemetry.saveAndFlush(event);
            var location=new LocationEntity();location.setDevice(d);location.setRecordedAt(at);locations.saveAndFlush(location);
            var reading=new FuelReading();reading.setDevice(d);reading.setEventTime(at);fuel.saveAndFlush(reading);
            var video=new DashcamEvent();video.setDevice(d);video.setEventTime(at);video.setEventType("VERIFICATION");cameras.saveAndFlush(video);
            var alert=new DeviceAlert();alert.setDevice(d);alert.setAlertTime(at);alert.setAlertType(com.trackpro.alert.AlertType.POWER_CUT);alerts.saveAndFlush(alert);
            var trip=new TripEntity();trip.setDevice(d);trip.setStartedAt(at);trip.setEndedAt(at.plusSeconds(1));trip.setStatus("COMPLETED");trips.saveAndFlush(trip);
            var message=new SmsAuditLog();message.setRelatedImei(d.getImei());message.setDirection("OUTBOUND");message.setProvider("fixture");message.setSentAt(at);messages.saveAndFlush(message);
        }
        var page=PageRequest.of(0,20);assertEquals(1,telemetry.findByDeviceIdOrderByReceivedAtDesc(d.getId(),page).getTotalElements());
        assertEquals(1,fuel.findHistory(d.getId(),now.minusSeconds(300),now,page).size());assertEquals(1,cameras.findByDeviceIdOrderByEventTimeDesc(d.getId(),page).getTotalElements());
        assertEquals(1,alerts.findByDeviceIdOrderByAlertTimeDesc(d.getId(),page).getTotalElements());assertEquals(1,trips.findByDeviceIdInAndStartedAtBetweenOrderByStartedAtDesc(List.of(d.getId()),now.minusSeconds(300),now,page).size());
        assertEquals(1,messages.findForReport(List.of(d.getImei()),false,now.minusSeconds(300),now,page).size());
        assertEquals(1,locations.findHistory(d.getId(),now.minusSeconds(300),now,page).size());
        assertEquals(1,locations.findLatestForDevices(List.of(d.getId())).size());
        for(String table:List.of("telemetry_events","locations","fuel_readings","dashcam_events","device_alerts","trips"))
            assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE device_id=?",Integer.class,d.getId()),table+" raw records must remain");
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM sms_audit_log WHERE related_imei=?",Integer.class,d.getImei()));
    }
}
