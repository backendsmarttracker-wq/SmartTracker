package com.trackpro.video;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoEvidenceRequestsTest {
    RecordingResourceStoreTest fixture;VideoEvidenceRequests evidence;UUID event;String identifier="00112233445566778899aabbccdd01ff";
    @BeforeEach void setup()throws Exception{
        fixture=new RecordingResourceStoreTest();fixture.setup();when(fixture.identities.transport(fixture.device)).thenAnswer(call->fixture.identity);when(fixture.identities.transport("999000123456")).thenAnswer(call->fixture.identity);
        event=UUID.randomUUID();fixture.jdbc.update("INSERT INTO dashcam_events(id,device_id,event_time,event_type,severity) VALUES(?,?,CURRENT_TIMESTAMP,'FORWARD_COLLISION','CRITICAL')",event,fixture.device);
        evidence=new VideoEvidenceRequests(fixture.jdbc,fixture.identities,fixture.commands,new RecorderProperties(true,5019,5020,2121,53000,53031,"example.test","192.0.2.1"),new DataSourceTransactionManager(fixture.source));
    }
    @AfterEach void close(){fixture.close();}
    @Test void committedIntentSurvivesWorkerRecreationAndRetryKeepsTheSameTransferIdentity(){
        UUID id=evidence.prepare(fixture.device,event,identifier);assertEquals(id,evidence.prepare(fixture.device,event,identifier));assertEquals(0,fixture.jdbc.queryForObject("SELECT count(*) FROM video_recorder_commands",Integer.class));
        evidence.dispatch(id);var row=fixture.jdbc.queryForMap("SELECT * FROM video_evidence_requests WHERE id=?",id);UUID command=(UUID)row.get("command_id");var first=fixture.jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=?",command);assertNotNull(first.get("admission_until"));assertEquals("CRITICAL",row.get("retention_class"));assertEquals(1,((Number)row.get("retry_stage")).intValue());
        fixture.jdbc.update("UPDATE video_evidence_requests SET created_at=?,next_attempt_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(601)),Timestamp.from(Instant.now().minusSeconds(1)),id);
        var restarted=new VideoEvidenceRequests(fixture.jdbc,fixture.identities,fixture.commands,new RecorderProperties(true,5019,5020,2121,53000,53031,"example.test","192.0.2.1"),new DataSourceTransactionManager(fixture.source));restarted.dispatch(id);
        var second=fixture.jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=?",command);assertEquals(first.get("arguments"),second.get("arguments"));assertNotEquals(first.get("sequence"),second.get("sequence"));assertEquals(1,fixture.jdbc.queryForObject("SELECT count(*) FROM video_recorder_commands",Integer.class));assertEquals(1,fixture.jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='VIDEO_EVIDENCE_RETRY'",Integer.class));
    }
    @Test void finalRetryShowsNoMediaAndDoesNotInventEvidence(){
        UUID id=evidence.prepare(fixture.device,event,identifier);evidence.dispatch(id);
        fixture.jdbc.update("UPDATE video_evidence_requests SET created_at=?,deadline_at=?,next_attempt_at=?,retry_stage=3 WHERE id=?",Timestamp.from(Instant.now().minusSeconds(7201)),Timestamp.from(Instant.now().minusSeconds(1)),Timestamp.from(Instant.now().minusSeconds(1)),id);evidence.dispatch(id);
        var row=fixture.jdbc.queryForMap("SELECT state,retry_stage FROM video_evidence_requests WHERE id=?",id);assertEquals("NO_MEDIA",row.get("state"));assertEquals(4,((Number)row.get("retry_stage")).intValue());assertEquals(0,fixture.jdbc.queryForObject("SELECT count(*) FROM video_media",Integer.class));
        evidence.dispatch(id);assertEquals(1,fixture.jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='VIDEO_EVIDENCE_RETRY'",Integer.class));
    }
    @Test void licenceRevocationCancelsPendingDownlink(){
        UUID id=evidence.prepare(fixture.device,event,identifier);when(fixture.identities.transport(fixture.device)).thenThrow(new org.springframework.security.access.AccessDeniedException("Revoked"));evidence.dispatch(id);assertEquals("CANCELLED",fixture.jdbc.queryForObject("SELECT state FROM video_evidence_requests WHERE id=?",String.class,id));assertEquals(0,fixture.jdbc.queryForObject("SELECT count(*) FROM video_recorder_commands",Integer.class));
    }
    @Test void receivingAllRawFilesDoesNotClaimCloudReadinessAndRetainsTrustedAlarmContext(){
        UUID request=evidence.prepare(fixture.device,event,identifier);evidence.dispatch(request);UUID command=fixture.jdbc.queryForObject("SELECT command_id FROM video_evidence_requests WHERE id=?",UUID.class,request),media=UUID.randomUUID();
        fixture.jdbc.update("INSERT INTO video_attachment_admissions(command_id,manifest) VALUES(?,'[]')",command);fixture.jdbc.update("INSERT INTO video_attachment_files(command_id,name,media_id,size_bytes,state) VALUES(?,'clip.mp4',?,4,'RECEIVED')",command,media);
        var file=new VideoLocalFiles.Local(media,fixture.device,"not-a-trusted-event-name",4,Instant.now(),"video/mp4","mp4",VideoMediaPolicy.Kind.ORIGINAL,fixture.organisation,null);
        var catalogue=new VideoMediaCatalogue(fixture.jdbc,new DataSourceTransactionManager(fixture.source),new VideoEvidenceContext(fixture.jdbc));assertTrue(catalogue.stage(file));evidence.drain();assertEquals("RECEIVING",fixture.jdbc.queryForObject("SELECT state FROM video_evidence_requests WHERE id=?",String.class,request));
        var row=fixture.jdbc.queryForMap("SELECT event_id,retention_class,captured_at FROM video_media WHERE id=?",media);assertEquals(event,row.get("event_id"));assertEquals("CRITICAL",row.get("retention_class"));assertNotNull(row.get("captured_at"));
        fixture.jdbc.update("UPDATE video_media SET upload_state='STORED',sha256=? WHERE id=?","0".repeat(64),media);evidence.drain();assertEquals("READY",fixture.jdbc.queryForObject("SELECT state FROM video_evidence_requests WHERE id=?",String.class,request));
        assertEquals(VideoMediaPolicy.Retention.ALARM,new VideoEvidenceContext(fixture.jdbc).resolve(file,UUID.randomUUID()).retention());
    }
    @Test void rolledBackAlarmRollsBackItsEvidenceIntentBeforeAnyDownlink(){
        UUID alarm=UUID.randomUUID();var transaction=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(fixture.source));
        assertThrows(IllegalStateException.class,()->transaction.execute(status->{fixture.jdbc.update("INSERT INTO dashcam_events(id,device_id,event_time,event_type,severity) VALUES(?,?,CURRENT_TIMESTAMP,'SOS','CRITICAL')",alarm,fixture.device);evidence.prepare(fixture.device,alarm,identifier);throw new IllegalStateException("Alarm transaction failed");}));
        assertEquals(0,fixture.jdbc.queryForObject("SELECT count(*) FROM dashcam_events WHERE id=?",Integer.class,alarm));assertEquals(0,fixture.jdbc.queryForObject("SELECT count(*) FROM video_evidence_requests WHERE event_id=?",Integer.class,alarm));assertEquals(0,fixture.jdbc.queryForObject("SELECT count(*) FROM video_recorder_commands",Integer.class));
    }
}
