package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoProcessingWorkerTest {
    @TempDir Path root;
    VideoStorage storage;VideoProcessingCatalogue catalogue;VideoEvidenceTranscoder transcode;VideoProcessingWorker worker;VideoProcessingCatalogue.Job job;
    @BeforeEach void setup()throws Exception{
        storage=mock(VideoStorage.class);catalogue=mock(VideoProcessingCatalogue.class);transcode=mock(VideoEvidenceTranscoder.class);when(storage.configured()).thenReturn(true);
        Path original=root.resolve("original");Files.write(original,new byte[]{1,2,3,4});var row=new VideoMediaCatalogue.Row(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"original-key","video/mp4",4,VideoStorage.sha256(original),Instant.now(),Instant.now(),Instant.now().plusSeconds(3600),false,"STORED",null,null);job=new VideoProcessingCatalogue.Job(row,UUID.randomUUID(),1);when(catalogue.claim()).thenReturn(job);
        worker=new VideoProcessingWorker(storage,catalogue,new VideoDerivedFiles(root.toString(),new ObjectMapper()),transcode,new VideoProcessingProperties(true,"ffmpeg","ffprobe",30),new ObjectMapper());
    }
    @AfterEach void close(){worker.close();}
    @Test void incorrectCloudBytesCannotBeConvertedAndOriginalsAreNeverDeleted()throws Exception{
        when(storage.get("original-key")).thenReturn(new ByteArrayInputStream(new byte[]{4,3,2,1}));assertTrue(worker.processOne());verify(catalogue).failed(eq(job),eq("IOException"),eq(false));verifyNoInteractions(transcode);verify(storage,never()).delete(anyString());verify(catalogue,never()).complete(any(),anyString());
        try(var files=Files.list(root.resolve("recorder-spool"))){assertEquals(0,files.count());}
    }
    @Test void unsupportedVerifiedOriginalsAreFlaggedForReviewWithoutFabricatedDerivatives()throws Exception{
        when(storage.get("original-key")).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3,4}));when(transcode.probe(any())).thenThrow(new VideoEvidenceTranscoder.Review("Unsupported media"));assertTrue(worker.processOne());verify(catalogue).failed(job,"Unsupported media",true);verify(catalogue,never()).derived(any(),any(),any(),anyString(),anyString());verify(storage,never()).delete(anyString());
    }
}
