package com.trackpro.video;

import com.trackpro.mettax.MettaFiles;
import com.trackpro.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoProcessingCatalogueTest {
    @TempDir Path root;
    RecordingResourceStoreTest db;VideoMediaCatalogue media;VideoProcessingCatalogue processing;VideoDerivedFiles files;VideoMediaService service;
    UUID original;
    @BeforeEach void setup()throws Exception{
        db=new RecordingResourceStoreTest();db.setup();var manager=new DataSourceTransactionManager(db.source);media=new VideoMediaCatalogue(db.jdbc,manager);files=new VideoDerivedFiles(root.toString(),db.json);processing=new VideoProcessingCatalogue(db.jdbc,manager,files);
        original=new MettaFiles(root.toString(),db.json).store(db.device,new byte[]{1,2,3,4},"evidence.h264",2).id();media.stage(new VideoLocalFiles(root.toString(),db.json).read(db.device,original));db.jdbc.update("UPDATE video_media SET upload_state='STORED',sha256=? WHERE id=?","0".repeat(64),original);
        var directory=mock(com.trackpro.service.DeviceDirectoryService.class);var device=mock(com.trackpro.model.DeviceEntity.class,RETURNS_DEEP_STUBS);when(device.getId()).thenReturn(db.device);when(device.getDeviceType()).thenReturn("Dashcam");when(device.getOrganisation().getId()).thenReturn(db.organisation);when(directory.require(eq(db.device),any())).thenReturn(device);
        service=new VideoMediaService(media,mock(VideoStorage.class),directory,mock(com.trackpro.licensing.DeviceLicenceGate.class),db.jdbc,manager,new ObjectMapper());
    }
    @AfterEach void close(){db.close();}
    Path output(VideoProcessingCatalogue.Job job)throws Exception{Path output=files.work(job.lease()).resolve("PLAYABLE.mp4");Files.write(output,new byte[]{5,6,7});return output;}
    @Test void aSingleGlobalLeaseSurvivesWorkerRecreationAndDerivedFilesAreIdempotent()throws Exception{
        var job=processing.claim();assertNotNull(job);assertNull(new VideoProcessingCatalogue(db.jdbc,new DataSourceTransactionManager(db.source),files).claim());
        Path output=output(job);UUID derived=processing.derived(job,VideoMediaPolicy.Kind.PLAYABLE,output,"video/mp4","mp4");assertTrue(processing.has(job,VideoMediaPolicy.Kind.PLAYABLE));assertEquals(derived,processing.derived(job,VideoMediaPolicy.Kind.PLAYABLE,output,"video/mp4","mp4"));
        assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM video_media WHERE source_media_id=?",Integer.class,original));assertArrayEquals(new byte[]{1,2,3,4},Files.readAllBytes(new VideoLocalFiles(root.toString(),db.json).path(db.device,original)));
        processing.complete(job,"{\"codec\":\"h264\"}");assertEquals("READY",service.summary(original).processingState());assertEquals("h264",service.summary(original).mediaMetadata().path("codec").asText());assertNull(processing.claim());
    }
    @Test void familyHoldsProtectExistingAndFutureDerivativesAndDeletionCannotBeReversed()throws Exception{
        var job=processing.claim();UUID playable=processing.derived(job,VideoMediaPolicy.Kind.PLAYABLE,output(job),"video/mp4","mp4");assertTrue(service.hold(playable,true,"Incident investigation").legalHold());
        Path preview=files.work(job.lease()).resolve("PREVIEW_480.webp");Files.write(preview,new byte[]{8,9});UUID thumbnail=processing.derived(job,VideoMediaPolicy.Kind.PREVIEW_480,preview,"image/webp","webp");assertTrue(media.find(thumbnail).orElseThrow().legalHold());assertTrue(service.family(original).stream().allMatch(VideoMediaService.Summary::legalHold));
        service.hold(original,false,"Investigation complete");assertTrue(service.family(playable).stream().noneMatch(VideoMediaService.Summary::legalHold));
        db.jdbc.update("UPDATE video_media SET upload_state='DELETING' WHERE id=?",thumbnail);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.hold(original,true,"Cannot resurrect deleted media"));assertFalse(media.find(original).orElseThrow().legalHold());
    }
    @Test void ownershipChangesAndExpiredMediaCannotBeProcessedAndFailuresKeepOriginals()throws Exception{
        var job=processing.claim();db.jdbc.update("UPDATE devices SET data_visible_from=? WHERE id=?",Timestamp.from(Instant.now().plusSeconds(5)),db.device);assertThrows(IllegalStateException.class,()->processing.derived(job,VideoMediaPolicy.Kind.PLAYABLE,output(job),"video/mp4","mp4"));
        processing.failed(job,"Unsupported recorder encoding",true);assertEquals("REVIEW",service.summary(original).processingState());assertEquals("STORED",media.find(original).orElseThrow().state());
        db.jdbc.update("UPDATE devices SET data_visible_from=NULL WHERE id=?",db.device);db.jdbc.update("UPDATE video_media SET processing_state='PENDING',next_process_at=CURRENT_TIMESTAMP,expires_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),original);assertNull(processing.claim());
        db.jdbc.update("UPDATE video_media SET legal_hold=true WHERE id=?",original);assertNotNull(processing.claim());
    }
}
