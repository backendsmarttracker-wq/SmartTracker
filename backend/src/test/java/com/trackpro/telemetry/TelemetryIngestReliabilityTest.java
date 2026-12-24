package com.trackpro.telemetry;

import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.security.AuthAbuseGuard;
import com.trackpro.telemetry.netty.*;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

/** Real ingestion against the embedded database: per-record packet handling, event-time ordering and fuel identity. */
@SpringBootTest @AutoConfigureMockMvc(print=MockMvcPrint.NONE) @ActiveProfiles("test")
class TelemetryIngestReliabilityTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean AuthAbuseGuard abuse;
    @Autowired TelemetryService ingestion;@Autowired DeviceRepository devices;@Autowired OrganisationRepository accounts;
    @Autowired TelemetryEventRepository telemetry;@Autowired FuelReadingRepository fuel;@Autowired JdbcTemplate jdbc;@Autowired org.springframework.transaction.PlatformTransactionManager transactions;

    @Autowired com.trackpro.service.AlertRuleService alertRules;
    DeviceEntity tracker(){
        var account=new OrganisationEntity();account.setName("Ingest fixture");account.setSlug("ingest-"+UUID.randomUUID());account.setAdminEmail("contact@example.test");account.setVehicleLimit(5);account=accounts.saveAndFlush(account);alertRules.seedDefaults(account);
        var d=new DeviceEntity();d.setImei("86"+String.format("%013d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),10000000000000L)));d.setName("Ingest fixture");d.setOrganisation(account);return devices.saveAndFlush(d);
    }
    DeviceFrame.Builder fix(DeviceEntity d,Instant at,double lat){return DeviceFrame.builder().imei(d.getImei()).eventTime(at).latitude(lat).longitude(3.4).speedKph(0d).satellites(9).gpsFix(true);}
    long stored(DeviceEntity d){return jdbc.queryForObject("SELECT count(*) FROM telemetry_events WHERE device_id=?",Long.class,d.getId());}
    @Autowired TelemetryAlertJobRepository alertJobs;
    /** PENDING when the record has open alert-rule work in the queue, NONE when it enqueued nothing. */
    String alertStatus(DeviceEntity d,Instant at){
        var row=telemetry.findByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(d.getId(),org.springframework.data.domain.PageRequest.of(0,20)).stream()
            .filter(candidate->candidate.getEventTime().equals(at)).findFirst().orElseThrow();
        return queue(row);
    }
    String queue(TelemetryEvent row){return alertJobs.findById(row.getId()).map(TelemetryAlertJob::getStatus).orElse("NONE");}

    @Test void aBufferWithOneInvalidRecordDrainsValidSiblingsAreStoredAndTheAckIsSent(){
        var d=tracker();Instant base=Instant.now().minusSeconds(120).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var clockAhead=fix(d,Instant.now().plusSeconds(3600),6.51).build();
        var packet=new TelemetryPacket(List.of(fix(d,base,6.50).build(),clockAhead,fix(d,base.plusSeconds(30),6.52).build()),new byte[]{0,0,0,3});
        for(int delivery=1;delivery<=2;delivery++){
            var channel=new EmbeddedChannel(new TelemetryFrameHandler(ingestion));
            try{
                channel.writeInbound(packet);ByteBuf ack=channel.readOutbound();
                assertNotNull(ack,"the tracker must receive the acknowledgement and advance its buffer");assertEquals(3,ack.readInt());ack.release();assertTrue(channel.isOpen());
            }finally{channel.finishAndReleaseAll();}
            assertEquals(2,stored(d),"valid siblings commit exactly once across retransmissions");
            assertEquals(delivery,jdbc.queryForObject("SELECT rejected_count FROM telemetry_rejections WHERE device_id=? AND reason='CLOCK_AHEAD'",Long.class,d.getId()));
        }
    }

    @Test void anUnregisteredTrackerIsNeverAcknowledged(){
        var frame=DeviceFrame.builder().imei("7"+String.format("%014d",Math.floorMod(UUID.randomUUID().getMostSignificantBits(),100000000000000L))).eventTime(Instant.now()).latitude(6.5).longitude(3.4).build();
        var channel=new EmbeddedChannel(new TelemetryFrameHandler(ingestion));
        try{channel.writeInbound(new TelemetryPacket(List.of(frame),new byte[]{0,0,0,1}));assertNull(channel.readOutbound());assertFalse(channel.isOpen());}
        finally{channel.finishAndReleaseAll();}
    }

    @Test void aServerTimedHeartbeatDoesNotDemoteTheNextRealFixAndParkedHeartbeatsCreateNoAlertJob(){
        var d=tracker();Instant first=Instant.now().minusSeconds(300).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        ingestion.ingestPacket(List.of(fix(d,first,6.50).ignition(false).build()));
        // Heartbeat without device time: stamped at receipt, ignition still off.
        ingestion.ingestPacket(List.of(DeviceFrame.builder().imei(d.getImei()).ignition(false).powerCut(false).gsmSignal(4).rawPayload("02060400").build()));
        var heartbeat=telemetry.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(d.getId()).orElseThrow();
        assertNull(heartbeat.getLatitude());assertEquals("NONE",queue(heartbeat),"a parked heartbeat cannot trigger any rule");
        Instant next=Instant.now().minusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        ingestion.ingestPacket(List.of(fix(d,next,6.60).ignition(false).build()));
        assertEquals("PENDING",alertStatus(d,next),"the device-timed fix is live even though the heartbeat's server time is newer");
        assertEquals(6.60,telemetry.findLatestValidPosition(d.getId()).orElseThrow().getLatitude());
        // An ignition change carried only by a heartbeat still reaches the rules.
        ingestion.ingestPacket(List.of(DeviceFrame.builder().imei(d.getImei()).ignition(true).rawPayload("06060400").build()));
        assertEquals("PENDING",queue(telemetry.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(d.getId()).orElseThrow()));
    }

    @Test void ingestionMaintainsTheLatestStateRowAndLateBufferedRecordsDoNotOverwriteIt(){
        var d=tracker();Instant newer=Instant.now().minusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.SECONDS),older=newer.minusSeconds(600);
        ingestion.ingestPacket(List.of(fix(d,newer,6.70).build()));
        ingestion.ingestPacket(List.of(fix(d,older,6.10).build()));
        assertEquals(2,stored(d));
        assertEquals(6.70,jdbc.queryForObject("SELECT latitude FROM device_latest_state WHERE device_id=?",Double.class,d.getId()),1e-9);
        assertEquals(jdbc.queryForObject("SELECT id FROM telemetry_events WHERE device_id=? ORDER BY event_time DESC,received_at DESC,id DESC FETCH FIRST 1 ROW ONLY",UUID.class,d.getId()),
                jdbc.queryForObject("SELECT event_id FROM device_latest_state WHERE device_id=?",UUID.class,d.getId()));
    }
    @Test void anInvalidFixIsStoredForRulesButNeverMovesTheLatestPosition(){
        var d=tracker();Instant valid=Instant.now().minusSeconds(120).truncatedTo(java.time.temporal.ChronoUnit.SECONDS),lost=valid.plusSeconds(60);
        ingestion.ingestPacket(List.of(fix(d,valid,6.50).build(),fix(d,lost,0.01).satellites(0).gpsFix(false).build()));
        assertEquals(2,stored(d));assertEquals("PENDING",alertStatus(d,lost),"the GPS-loss rule must be able to evaluate the invalid fix");
        assertEquals(6.50,telemetry.findLatestValidPosition(d.getId()).orElseThrow().getLatitude());
        assertEquals(6.50,telemetry.findLatestForDevices(List.of(d.getId())).get(0).getLatitude());
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status->{
            var latestReport=telemetry.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(d.getId()).orElseThrow();
            assertEquals(lost,latestReport.getEventTime());
            assertEquals(6.50,ingestion.composeLatestTelemetry(latestReport,telemetry.findLatestValidPosition(d.getId()).orElse(null)).latitude());
            assertNull(ingestion.composeLatestTelemetry(latestReport,null).latitude());
        });
    }

    @Test void redeliveredFuelSamplesAreIdempotentAndUseDeviceCaptureTime(){
        var d=tracker();Instant sampled=Instant.now().minusSeconds(90).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        ingestion.ingestFuelPacket(d.getImei(),null,null,80.0,null,null,null,"A",sampled.minusSeconds(60));
        var first=ingestion.ingestFuelPacket(d.getImei(),null,null,50.0,null,null,null,"A",sampled);
        var again=ingestion.ingestFuelPacket(d.getImei(),null,null,50.0,null,null,null,"A",sampled);
        assertEquals(first.id(),again.id());assertEquals(sampled,first.eventTime());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM fuel_readings WHERE device_id=?",Long.class,d.getId()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM device_alerts WHERE device_id=? AND alert_type='FUEL_DRAINAGE'",Long.class,d.getId()),"a single percentage drop is not a confirmed fuel-loss event");
        assertThrows(TelemetryRejectedException.class,()->ingestion.ingestFuelPacket(d.getImei(),null,null,49.0,null,null,null,"A",Instant.now().plusSeconds(3600)));
    }

    @Test void voltageFromBeforeAnOwnershipTransferIsNotReusedAfterIt(){
        var d=tracker();
        ingestion.ingestPacket(List.of(fix(d,Instant.now().minusSeconds(60),6.5).voltageMv(12600).build()));
        assertEquals(12600,ingestion.lastKnownVoltageMv(devices.findById(d.getId()).orElseThrow()));
        var moved=devices.findById(d.getId()).orElseThrow();moved.setDataVisibleFrom(Instant.now());devices.saveAndFlush(moved);
        assertNull(ingestion.lastKnownVoltageMv(devices.findById(d.getId()).orElseThrow()));
    }

    @Test void lastKnownStatusIsReadFromRecentReportsAndFollowsNewOnes(){
        var d=tracker();Instant start=Instant.now().minusSeconds(200).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        ingestion.ingestPacket(List.of(DeviceFrame.builder().imei(d.getImei()).eventTime(start).ignition(false).powerCut(false).lowInternalBattery(false).gsmSignal(3).rawPayload("BAT VOL:12.6").build()));
        ingestion.ingestPacket(List.of(fix(d,start.plusSeconds(60),6.5).build()));
        var latest=composed(d);
        assertEquals(12600,latest.voltageMv());assertEquals(3,latest.gsmSignal());assertEquals(false,latest.powerCut());assertEquals(false,latest.lowInternalBattery());
        ingestion.ingestPacket(List.of(DeviceFrame.builder().imei(d.getImei()).eventTime(start.plusSeconds(90)).powerCut(true).lowInternalBattery(true).build()));
        ingestion.ingestPacket(List.of(fix(d,start.plusSeconds(120),6.6).build()));
        latest=composed(d);
        assertEquals(12600,latest.voltageMv());assertEquals(true,latest.powerCut());assertEquals(true,latest.lowInternalBattery());
    }
    private com.trackpro.dto.telemetry.TelemetryEventDto composed(DeviceEntity d){
        return new org.springframework.transaction.support.TransactionTemplate(transactions).execute(status->ingestion.composeLatestTelemetry(
            telemetry.findTopByDeviceIdOrderByEventTimeDescReceivedAtDescIdDesc(d.getId()).orElseThrow(),telemetry.findLatestValidPosition(d.getId()).orElse(null)));
    }
}
