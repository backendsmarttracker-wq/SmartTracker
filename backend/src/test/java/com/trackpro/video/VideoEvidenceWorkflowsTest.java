package com.trackpro.video;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class VideoEvidenceWorkflowsTest {
    RecordingResourceStoreTest db; VideoEvidenceWorkflows workflows; UUID event=UUID.randomUUID();
    @BeforeEach void setup() throws Exception {
        db=new RecordingResourceStoreTest();db.setup();
        db.jdbc.execute("ALTER TABLE devices ADD COLUMN archived_at timestamp with time zone");
        db.jdbc.execute("ALTER TABLE devices ADD COLUMN gateway_device_id uuid");
        db.jdbc.execute("CREATE TABLE video_event_details(event_id uuid,organisation_id uuid)");
        try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V98__video_evidence_workflows.sql").getInputStream()) { for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";")) if(!sql.isBlank())db.jdbc.execute(sql); }
        db.jdbc.update("INSERT INTO dashcam_events VALUES(?,?,CURRENT_TIMESTAMP,'FORWARD_COLLISION','CRITICAL')",event,db.device);
        db.jdbc.update("INSERT INTO video_event_details VALUES(?,?)",event,db.organisation);
        workflows=new VideoEvidenceWorkflows(db.jdbc,mock(com.trackpro.service.DeviceDirectoryService.class),mock(com.trackpro.licensing.DeviceLicenceGate.class),db.json,new DataSourceTransactionManager(db.source));
    }
    @AfterEach void close(){db.close();}
    @Test void falseAlarmReviewPreservesOriginalAndKeepsAppendOnlyAudit(){
        UUID request=UUID.randomUUID();var note=new VideoEvidenceWorkflows.AnnotationRequest(request,"Reviewed the original",List.of("Review"),true,"Camera obstruction");
        workflows.annotate(db.device,event,note);workflows.annotate(db.device,event,note);
        assertEquals(1,workflows.notes(db.device,event,20,0).total());assertTrue(workflows.notes(db.device,event,20,0).falsePositive());
        assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM dashcam_events",Integer.class));
        assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->workflows.annotate(db.device,event,new VideoEvidenceWorkflows.AnnotationRequest(request,"Changed",List.of(),false,"Changed")));
    }
    @Test void ownershipBoundaryAndForeignAccountCannotReviewOldEvents(){
        db.jdbc.update("UPDATE video_event_details SET organisation_id=?",UUID.randomUUID());
        assertThrows(com.trackpro.exception.NotFoundException.class,()->workflows.notes(db.device,event,20,0));
        db.jdbc.update("UPDATE video_event_details SET organisation_id=?",db.organisation);
        db.jdbc.update("UPDATE devices SET data_visible_from=DATEADD('DAY',1,CURRENT_TIMESTAMP)");
        assertThrows(com.trackpro.exception.NotFoundException.class,()->workflows.notes(db.device,event,20,0));
    }
    @Test void sharedVideoRangesAreBoundedAndRejectMultipartAndOverflow(){
        assertEquals(4*1024*1024,VideoEvidenceShares.range("bytes=0-",20L*1024*1024).bytes());
        assertEquals(90,VideoEvidenceShares.range("bytes=-10",100).start());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->VideoEvidenceShares.range("bytes=0-1,4-5",100));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->VideoEvidenceShares.range("bytes=100-",100));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->VideoEvidenceShares.range("bytes=999999999999999999999-",100));
    }
}
