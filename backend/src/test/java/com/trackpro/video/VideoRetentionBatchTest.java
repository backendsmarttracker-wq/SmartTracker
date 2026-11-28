package com.trackpro.video;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoRetentionBatchTest {
    @TempDir Path root;
    VideoMediaCatalogueTest fixture;VideoMediaWorker worker;
    @BeforeEach void setup()throws Exception{fixture=new VideoMediaCatalogueTest();fixture.root=root;fixture.setup();worker=new VideoMediaWorker(fixture.storage,fixture.files,fixture.catalogue);}
    @AfterEach void close(){Thread.interrupted();worker.close();fixture.close();}
    void evidence(int count,boolean hold){for(int n=0;n<count;n++)fixture.jdbc.update("INSERT INTO video_media(id,organisation_id,device_id,kind,object_key,content_type,size_bytes,received_at,retention_class,expires_at,legal_hold,upload_state) VALUES(?,?,?,'ORIGINAL',?,'video/mp4',4,CURRENT_TIMESTAMP,'ALARM',?,?,'STORED')",UUID.randomUUID(),fixture.organisation,fixture.device,"test-key-"+UUID.randomUUID(),Timestamp.from(Instant.now().minusSeconds(60)),hold);}
    @Test void boundedBatchesContinuePastOneHundredFilesAndNeverDeleteHeldEvidence(){evidence(103,false);evidence(1,true);ReflectionTestUtils.setField(worker,"retentionMaxDeletes",101);doAnswer(call->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());return null;}).when(fixture.storage).delete(anyString());var first=worker.retentionBatch();assertEquals(101,first.deleted());assertTrue(first.more());var second=worker.retentionBatch();assertEquals(2,second.deleted());assertFalse(second.more());verify(fixture.storage,times(103)).delete(anyString());assertEquals(1,fixture.jdbc.queryForObject("SELECT count(*) FROM video_media WHERE legal_hold=true AND deleted_at IS NULL",Integer.class));}
    @Test void repeatedProviderOutageTripsTheCircuitAndDefersFairRetriesWithoutLosingRows(){evidence(5,false);doThrow(new IllegalStateException("provider-private-credential")).when(fixture.storage).delete(anyString());var batch=worker.retentionBatch();assertEquals(3,batch.failed());assertTrue(batch.interruptedOrCircuit());assertTrue(batch.more());assertEquals(5,fixture.jdbc.queryForObject("SELECT count(*) FROM video_media WHERE deleted_at IS NULL",Integer.class));assertEquals(3,fixture.jdbc.queryForObject("SELECT count(*) FROM video_media WHERE delete_attempts=1 AND next_delete_at>CURRENT_TIMESTAMP AND last_delete_error='IllegalStateException'",Integer.class));verify(fixture.storage,times(3)).delete(anyString());doNothing().when(fixture.storage).delete(anyString());var healthy=worker.retentionBatch();assertEquals(2,healthy.deleted());assertTrue(healthy.more());fixture.jdbc.update("UPDATE video_media SET next_delete_at=CURRENT_TIMESTAMP WHERE deleted_at IS NULL");assertEquals(3,worker.retentionBatch().deleted());}
    @Test void runtimeBudgetAndCancellationStopBeforeAnotherProviderCall(){evidence(3,false);var time=new AtomicLong();worker.close();worker=new VideoMediaWorker(fixture.storage,fixture.files,fixture.catalogue,()->time.getAndAdd(3_000_000_000L));ReflectionTestUtils.setField(worker,"retentionBatchSeconds",5);assertEquals(1,worker.retentionBatch().deleted());verify(fixture.storage,times(1)).delete(anyString());Thread.currentThread().interrupt();var cancelled=worker.retentionBatch();assertEquals(0,cancelled.deleted());assertTrue(cancelled.interruptedOrCircuit());verify(fixture.storage,times(1)).delete(anyString());}
}
