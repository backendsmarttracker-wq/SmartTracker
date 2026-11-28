package com.trackpro.video;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoDerivedRecoveryTest {
    @TempDir Path root;
    VideoProcessingCatalogueTest fixture;RecordingResourceStoreTest db;
    @BeforeEach void setup()throws Exception{
        fixture=new VideoProcessingCatalogueTest();fixture.root=root;fixture.setup();db=fixture.db;try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V95__video_operations.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())db.jdbc.execute(sql);}
    }
    @AfterEach void close(){fixture.close();}
    UUID orphan()throws Exception{var job=fixture.processing.claim();Path output=fixture.output(job);UUID id=VideoDerivedFiles.identity(fixture.original,VideoMediaPolicy.Kind.PLAYABLE);fixture.files.adopt(db.device,id,output,"playable.mp4",db.organisation,null,job.source().received(),fixture.original,VideoMediaPolicy.Kind.PLAYABLE);db.jdbc.update("UPDATE video_media SET process_lease_until=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),fixture.original);return id;}
    Path data(UUID id){return root.resolve("derived").resolve(db.device.toString()).resolve(id+".data");}
    void cycle()throws Exception{fixture.processing.reconcile(100);fixture.processing.reconcile(100);}
    @Test void filesystemCommitBeforeDatabaseCommitRecoversExactlyOnceAndUsesTheCurrentHold()throws Exception{
        UUID id=orphan();Files.delete(data(id).resolveSibling(id+".json"));db.jdbc.update("UPDATE video_media SET legal_hold=true WHERE id=?",fixture.original);
        var recovery=fixture.processing.reconcile(100);assertEquals(1,recovery.recovered());var child=fixture.media.find(id).orElseThrow();assertTrue(child.legalHold());assertEquals("PENDING",child.state());assertTrue(Files.exists(data(id).resolveSibling(id+".json")));cycle();assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM video_media WHERE source_media_id=?",Integer.class,fixture.original));assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='VIDEO_DERIVED_RECOVERED'",Integer.class));assertArrayEquals(new byte[]{1,2,3,4},Files.readAllBytes(new VideoLocalFiles(root.toString(),db.json).path(db.device,fixture.original)));
    }
    @Test void oldAccountDerivedFilesCannotBeReattributedAfterTheDeviceTransfers()throws Exception{
        UUID id=orphan(),newAccount=UUID.randomUUID();db.jdbc.update("INSERT INTO organisations VALUES(?)",newAccount);db.jdbc.update("UPDATE devices SET organisation_id=? WHERE id=?",newAccount,db.device);assertEquals(0,fixture.processing.reconcile(100).recovered());assertTrue(fixture.media.find(id).isEmpty());assertTrue(Files.exists(data(id)));assertEquals("Derived evidence ownership changed",db.jdbc.queryForObject("SELECT reason FROM video_recovery_issues WHERE media_id=?",String.class,id));
    }
    @Test void expiredUnheldOrphansBecomeTombstonesAndOnlyDerivedBytesAreCleaned()throws Exception{
        UUID id=orphan();db.jdbc.update("UPDATE video_media SET expires_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),fixture.original);assertEquals(1,fixture.processing.reconcile(100).retired());var child=fixture.media.find(id).orElseThrow();assertEquals("DELETED",child.state());assertNotNull(child.deleted());
        var storage=mock(VideoStorage.class);var worker=new VideoMediaWorker(storage,new VideoLocalFiles(root.toString(),db.json),fixture.media);try{worker.cleanupStored();}finally{worker.close();}assertFalse(Files.exists(data(id)));assertTrue(Files.exists(new VideoLocalFiles(root.toString(),db.json).path(db.device,fixture.original)));verifyNoInteractions(storage);assertTrue(fixture.media.find(id).isPresent());
    }
    @Test void changedBytesAreNotInventedAsVerifiedEvidenceAndARepairResolvesTheIssue()throws Exception{
        UUID id=orphan();Files.write(data(id),new byte[]{7,6,5});assertEquals(0,fixture.processing.reconcile(100).recovered());assertTrue(fixture.media.find(id).isEmpty());assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM video_recovery_issues WHERE resolved_at IS NULL",Integer.class));Files.write(data(id),new byte[]{5,6,7});assertEquals(1,fixture.processing.reconcile(100).recovered());assertEquals(0,db.jdbc.queryForObject("SELECT count(*) FROM video_recovery_issues WHERE resolved_at IS NULL",Integer.class));
    }
    @Test void staleSpoolCleanupProtectsActiveFreshAndUnknownFiles()throws Exception{
        var active=fixture.processing.claim();Path activeDirectory=fixture.files.work(active.lease());Files.write(activeDirectory.resolve("source.data"),new byte[]{1});Path old=fixture.files.work(UUID.randomUUID());Files.write(old.resolve("source.data"),new byte[]{2});Path fresh=fixture.files.work(UUID.randomUUID());Files.write(fresh.resolve("source.data"),new byte[]{3});Path unknown=fixture.files.work(UUID.randomUUID());Files.write(unknown.resolve("source.data"),new byte[]{4});Files.writeString(unknown.resolve("unexpected.txt"),"leave for review");FileTime past=FileTime.from(Instant.now().minusSeconds(7200));for(Path directory:List.of(activeDirectory,old,unknown))Files.setLastModifiedTime(directory,past);
        assertEquals(1,fixture.files.cleanStaleWork(Set.of(active.lease()),Instant.now().minusSeconds(3600),32));assertFalse(Files.exists(old));assertTrue(Files.exists(activeDirectory.resolve("source.data")));assertTrue(Files.exists(fresh.resolve("source.data")));assertTrue(Files.exists(unknown.resolve("source.data")));assertTrue(Files.exists(unknown.resolve("unexpected.txt")));
    }
    @Test void expiredProcessingLeasesCannotAdoptOrRenewWork()throws Exception{
        var job=fixture.processing.claim();Path output=fixture.output(job);db.jdbc.update("UPDATE video_media SET process_lease_until=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),fixture.original);assertThrows(IllegalStateException.class,()->fixture.processing.renew(job));assertThrows(IllegalStateException.class,()->fixture.processing.derived(job,VideoMediaPolicy.Kind.PLAYABLE,output,"video/mp4","mp4"));assertTrue(Files.exists(output));
    }
}
