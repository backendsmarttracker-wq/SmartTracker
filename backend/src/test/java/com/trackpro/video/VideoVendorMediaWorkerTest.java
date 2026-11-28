package com.trackpro.video;
import com.trackpro.mettax.MettaFiles;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class VideoVendorMediaWorkerTest {
    @TempDir Path root;VideoVendorTestFixture f;VideoVendorHttp http;VideoVendorMediaWorker worker;VideoMediaCatalogue catalogue;VideoLocalFiles local;UUID media;
    @BeforeEach void setup()throws Exception{f=new VideoVendorTestFixture();f.setup("GENERIC");f.ingest(f.payload("media-alarm"));media=f.db.jdbc.queryForObject("SELECT media_id FROM video_vendor_media",UUID.class);http=mock(VideoVendorHttp.class);var storage=mock(VideoStorage.class);when(storage.configured()).thenReturn(true);local=new VideoLocalFiles(root.toString(),f.db.json);var context=new VideoEvidenceContext(f.db.jdbc){@Override public Context resolve(VideoLocalFiles.Local file,UUID organisation){return new VideoVendorMediaContext(f.db.jdbc).find(file,organisation);}};catalogue=new VideoMediaCatalogue(f.db.jdbc,f.transactions,context);worker=new VideoVendorMediaWorker(f.db.jdbc,f.vendors,http,f.cipher,f.licences,new MettaFiles(root.toString(),f.db.json),local,catalogue,storage,f.transactions,root.toString());
        when(http.media(anyString(),anySet(),any(Path.class),any(Runnable.class))).thenAnswer(call->{byte[] bytes=Files.readAllBytes(Path.of("../tools/fixtures/recorder-simulator.h264"));Files.write(call.getArgument(2),bytes,StandardOpenOption.CREATE_NEW);((Runnable)call.getArgument(3)).run();return (long)bytes.length;});}
    @AfterEach void close(){worker.close();f.close();}
    @Test void vendorOriginalsUseStableIdsTrustedContextAndWaitForVerifiedCloudReceipt()throws Exception{assertTrue(worker.runOne());var row=catalogue.find(media).orElseThrow();assertEquals(f.db.organisation,row.organisation());assertEquals("PENDING",row.state());assertEquals("CRITICAL",f.db.jdbc.queryForObject("SELECT retention_class FROM video_media WHERE id=?",String.class,media));assertEquals(1,f.db.jdbc.queryForObject("SELECT count(*) FROM video_media WHERE event_id IS NOT NULL",Integer.class));assertArrayEquals(Files.readAllBytes(Path.of("../tools/fixtures/recorder-simulator.h264")),Files.readAllBytes(local.path(f.db.device,media)));assertEquals("RECEIVING",f.db.jdbc.queryForObject("SELECT state FROM video_vendor_media",String.class));
        f.db.jdbc.update("UPDATE video_media SET upload_state='STORED',sha256=? WHERE id=?",VideoStorage.sha256(local.path(f.db.device,media)),media);f.db.jdbc.update("UPDATE video_vendor_media SET next_attempt_at=CURRENT_TIMESTAMP");assertTrue(worker.runOne());assertEquals("STORED",f.db.jdbc.queryForObject("SELECT state FROM video_vendor_media",String.class));verify(http,times(1)).media(anyString(),anySet(),any(),any());}
    @Test void checksumMismatchCannotEnterTheCatalogueOrPretendThereIsAClip(){f.db.jdbc.update("UPDATE video_vendor_media SET expected_sha256=?","f".repeat(64));assertTrue(worker.runOne());assertTrue(catalogue.find(media).isEmpty());assertFalse(Files.exists(local.path(f.db.device,media)));assertEquals("RETRY",f.db.jdbc.queryForObject("SELECT state FROM video_vendor_media",String.class));}
    @Test void ownershipChangesCancelTransfersBeforeAnyExternalRequest(){f.db.jdbc.update("UPDATE devices SET data_visible_from=? WHERE id=?",Timestamp.from(Instant.now()),f.db.device);assertTrue(worker.runOne());assertEquals("CANCELLED",f.db.jdbc.queryForObject("SELECT state FROM video_vendor_media",String.class));verifyNoInteractions(http);}
    @Test void temporaryRecoveryRemovesOnlyOldGeneratedFilesWithoutALiveLease()throws Exception{
        Path directory=root.resolve("recorder-spool/vendor-downloads");Files.createDirectories(directory);UUID intent=f.db.jdbc.queryForObject("SELECT id FROM video_vendor_media",UUID.class),lease=UUID.randomUUID();Path abandoned=directory.resolve(intent+"-"+UUID.randomUUID()+".part"),active=directory.resolve(intent+"-"+lease+".part"),unknown=directory.resolve("operator-notes.part");for(Path file:List.of(abandoned,active,unknown)){Files.writeString(file,"partial");Files.setLastModifiedTime(file,java.nio.file.attribute.FileTime.from(Instant.now().minusSeconds(900)));}f.db.jdbc.update("UPDATE video_vendor_media SET lease_token=?,lease_until=? WHERE id=?",lease,Timestamp.from(Instant.now().plusSeconds(180)),intent);
        assertEquals(1,worker.sweepTemporary());assertFalse(Files.exists(abandoned));assertTrue(Files.exists(active));assertTrue(Files.exists(unknown));
    }
}
