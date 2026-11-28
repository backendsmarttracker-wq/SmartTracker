package com.trackpro.video;
import com.trackpro.security.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class VideoEventOperationsTest {
    RecordingResourceStoreTest db;VideoEventOperations operations;UUID first=UUID.randomUUID(),second=UUID.randomUUID();
    @BeforeEach void setup()throws Exception{
        db=new RecordingResourceStoreTest();db.setup();try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V93__video_event_operations.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX")&&!sql.stripLeading().startsWith("INSERT INTO alert_rules"))db.jdbc.execute(sql);}
        var directory=mock(com.trackpro.service.DeviceDirectoryService.class);var device=mock(com.trackpro.model.DeviceEntity.class,RETURNS_DEEP_STUBS);when(device.getDeviceType()).thenReturn("Dashcam");when(device.getOrganisation().getId()).thenReturn(db.organisation);when(directory.require(eq(db.device),any())).thenReturn(device);
        operations=new VideoEventOperations(db.jdbc,directory,mock(com.trackpro.licensing.DeviceLicenceGate.class),db.json,new DataSourceTransactionManager(db.source),mock(com.trackpro.geocode.ReverseGeocodeService.class));
        for(UUID id:List.of(first,second)){db.jdbc.update("INSERT INTO dashcam_events VALUES(?,?,CURRENT_TIMESTAMP,'FORWARD_COLLISION','CRITICAL')",id,db.device);operations.record(id,db.device,db.organisation,new RecorderClock.Reading(Instant.now(),Instant.now(),"SOURCE"));}
    }
    @AfterEach void close(){db.close();}
    @Test void bulkHandlingIsAtomicAuditedIdempotentAndResolvedCannotBeReopened(){
        assertThrows(com.trackpro.exception.NotFoundException.class,()->operations.handle(db.device,List.of(first,UUID.randomUUID()),"ACKNOWLEDGED","Reviewing"));assertEquals(0,db.jdbc.queryForObject("SELECT count(*) FROM video_event_details WHERE handling_state<>'NEW'",Integer.class));assertEquals(0,db.jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));
        assertEquals(2,operations.handle(db.device,List.of(first,second),"ACKNOWLEDGED","Reviewing"));assertEquals(0,operations.handle(db.device,List.of(first,second),"ACKNOWLEDGED",null));assertEquals(2,db.jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));assertEquals(2,operations.handle(db.device,List.of(first,second),"RESOLVED","Reviewed"));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->operations.handle(db.device,List.of(first),"ACKNOWLEDGED",null));
    }
    @Test void crossAccountEventsAndOversizedBatchesAreRejected(){
        UUID foreign=UUID.randomUUID();db.jdbc.update("INSERT INTO organisations VALUES(?)",foreign);db.jdbc.update("UPDATE video_event_details SET organisation_id=? WHERE event_id=?",foreign,first);
        assertThrows(com.trackpro.exception.NotFoundException.class,()->operations.handle(db.device,List.of(first),"ACKNOWLEDGED",null));assertThrows(com.trackpro.exception.BadRequestException.class,()->operations.handle(db.device,Collections.nCopies(201,second),"RESOLVED",null));
    }
    @Test void preferencesBelongToTheCurrentUserAndHaveAnAuditEntry(){assertEquals(new VideoEventOperations.Preferences(true,false),operations.preferences());operations.preferences(new VideoEventOperations.Preferences(false,true));assertEquals(new VideoEventOperations.Preferences(false,true),operations.preferences());assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='VIDEO_NOTICE_PREFERENCES'",Integer.class));}
}
