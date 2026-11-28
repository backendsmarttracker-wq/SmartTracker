package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.mettax.MettaFiles;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoMediaCatalogueTest {
    @TempDir Path root;
    JdbcTemplate jdbc;VideoMediaCatalogue catalogue;VideoLocalFiles files;VideoStorage storage;VideoMediaWorker worker;
    UUID organisation,device,file;SingleConnectionDataSource source;
    @BeforeEach void setup()throws Exception{
        // Keep H2's schema-creation session alive: CHECK IN sets otherwise retain a closed session in H2 2.4.
        source=new SingleConnectionDataSource("jdbc:h2:mem:media_"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","",true);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,data_visible_from TIMESTAMP WITH TIME ZONE,archived_at TIMESTAMP WITH TIME ZONE,device_type VARCHAR(40))");
        jdbc.execute("CREATE TABLE dashcam_events(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE device_alerts(id UUID PRIMARY KEY)");
        try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V89__private_video_media.sql").getInputStream()){
            // H2 cannot model PostgreSQL partial indexes; exercise the actual table and queue SQL here.
            for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX"))jdbc.execute(sql);
        }
        organisation=UUID.randomUUID();device=UUID.randomUUID();jdbc.update("INSERT INTO organisations VALUES(?)",organisation);jdbc.update("INSERT INTO devices(id,organisation_id,device_type) VALUES(?,?,'Dashcam')",device,organisation);
        jdbc.execute("ALTER TABLE video_media ADD COLUMN source_media_id UUID");jdbc.execute("ALTER TABLE video_media ADD COLUMN processing_state VARCHAR(16) DEFAULT 'PENDING'");jdbc.execute("ALTER TABLE video_media ADD COLUMN process_error VARCHAR(160)");jdbc.execute("ALTER TABLE video_media ADD COLUMN media_metadata TEXT DEFAULT '{}'");
        catalogue=new VideoMediaCatalogue(jdbc,new DataSourceTransactionManager(source));files=new VideoLocalFiles(root.toString(),new ObjectMapper());
        storage=mock(VideoStorage.class);when(storage.configured()).thenReturn(true);worker=new VideoMediaWorker(storage,files,catalogue);
        var local=new MettaFiles(root.toString(),new ObjectMapper());file=local.store(device,new byte[]{1,2,3,4},"../name is never an object key".replace("../",""),2).id();
    }
    @AfterEach void close(){if(worker!=null)worker.close();if(source!=null)source.destroy();org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    void upload()throws Exception{
        catalogue.stage(files.read(device,file));
        doAnswer(invocation->new VideoStorage.Uploaded(4,invocation.getArgument(3))).when(storage).upload(anyString(),any(Path.class),anyString(),anyString(),any(Runnable.class));
        assertTrue(worker.uploadOne());assertEquals("STORED",catalogue.find(file).orElseThrow().state());
    }
    @Test void migrationIsIdempotentAndOnlyVerifiedStoredCopiesAllowLocalCleanup()throws Exception{
        var migration=new VideoLocalMigration(files,catalogue);assertEquals(1,migration.scan(100).queued());
        assertEquals(1,new VideoLocalMigration(files,catalogue).scan(100).alreadyKnown());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM video_media",Integer.class));
        when(storage.upload(anyString(),any(Path.class),anyString(),anyString(),any(Runnable.class))).thenThrow(new java.io.IOException("provider-private-message"));
        assertTrue(worker.uploadOne());assertTrue(Files.exists(files.path(device,file)));
        assertEquals("RETRY",catalogue.find(file).orElseThrow().state());assertEquals("IOException",jdbc.queryForObject("SELECT last_upload_error FROM video_media WHERE id=?",String.class,file));
        jdbc.update("UPDATE video_media SET next_upload_at=CURRENT_TIMESTAMP WHERE id=?",file);
        doAnswer(invocation->new VideoStorage.Uploaded(4,invocation.getArgument(3))).when(storage).upload(anyString(),any(Path.class),anyString(),anyString(),any(Runnable.class));
        assertTrue(worker.uploadOne());assertFalse(Files.exists(files.path(device,file)));assertTrue(Files.exists(root.resolve(device.toString()).resolve(file+".json")));
    }
    @Test void holdsBlockPurgeAndDeleteFailuresRemainRetryableCatalogueRows()throws Exception{
        upload();jdbc.update("UPDATE video_media SET expires_at=?,legal_hold=true WHERE id=?",java.sql.Timestamp.from(Instant.now().minusSeconds(1)),file);
        assertFalse(worker.purgeOne());verify(storage,never()).delete(anyString());
        jdbc.update("UPDATE video_media SET legal_hold=false WHERE id=?",file);
        doThrow(new IllegalStateException("private provider detail")).doNothing().when(storage).delete(anyString());
        assertTrue(worker.purgeOne());assertNull(catalogue.find(file).orElseThrow().deleted());assertFalse(worker.purgeOne());
        jdbc.update("UPDATE video_media SET next_delete_at=CURRENT_TIMESTAMP WHERE id=?",file);
        assertTrue(worker.purgeOne());assertNotNull(catalogue.find(file).orElseThrow().deleted());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM video_media WHERE id=?",Integer.class,file));assertEquals(2,jdbc.queryForObject("SELECT delete_attempts FROM video_media WHERE id=?",Integer.class,file));
    }
    @Test void ownershipBoundariesPreventMisattributingLegacyEvidence()throws Exception{
        jdbc.update("UPDATE devices SET data_visible_from=? WHERE id=?",java.sql.Timestamp.from(Instant.now().plusSeconds(1)),device);
        assertThrows(IllegalStateException.class,()->catalogue.stage(files.read(device,file)));assertTrue(Files.exists(files.path(device,file)));
    }
    @Test void administratorHoldIsAuditedAndCannotRaceAnAlreadyClaimedDeletion()throws Exception{
        upload();jdbc.execute("CREATE TABLE security_audit_events(id UUID,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP WITH TIME ZONE,details TEXT)");
        var directory=mock(com.trackpro.service.DeviceDirectoryService.class);var recorder=mock(com.trackpro.model.DeviceEntity.class,RETURNS_DEEP_STUBS);
        when(recorder.getId()).thenReturn(device);when(recorder.getDeviceType()).thenReturn("Dashcam");when(recorder.getOrganisation().getId()).thenReturn(organisation);
        when(directory.require(eq(device),any())).thenReturn(recorder);
        var service=new VideoMediaService(catalogue,storage,directory,mock(com.trackpro.licensing.DeviceLicenceGate.class),jdbc,new DataSourceTransactionManager(source),new ObjectMapper());
        var principal=new com.trackpro.security.TrackProUserPrincipal(UUID.randomUUID(),"admin@example.test","",true,List.of("ADMIN"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal,null,List.of()));
        assertTrue(service.hold(file,true,"Retain for incident investigation").legalHold());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='VIDEO_LEGAL_HOLD' AND subject_id=?",Integer.class,file));
        assertFalse(service.hold(file,false,"Investigation closed").legalHold());
        jdbc.update("UPDATE video_media SET upload_state='DELETING' WHERE id=?",file);
        assertEquals(409,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.hold(file,true,"Too late")).getStatusCode().value());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM security_audit_events",Integer.class));
    }
    @Test void aBoundRequestFinishingAfterTransferCannotBeAttributedToTheNewOwner()throws Exception{
        var receiver=new MettaFiles(root.toString(),new ObjectMapper());UUID id=UUID.randomUUID();var upload=receiver.beginBound(device,"late.mp4",2,4,id,organisation,null);
        receiver.chunk(upload,"late.mp4",0,new byte[]{1,2,3,4});receiver.completion(upload,"late.mp4",2,4);
        UUID newOrganisation=UUID.randomUUID();jdbc.update("INSERT INTO organisations VALUES(?)",newOrganisation);jdbc.update("UPDATE devices SET organisation_id=? WHERE id=?",newOrganisation,device);
        assertThrows(IllegalStateException.class,()->catalogue.stage(files.read(device,id)));assertTrue(Files.exists(files.path(device,id)));assertTrue(catalogue.find(id).isEmpty());
    }
}
