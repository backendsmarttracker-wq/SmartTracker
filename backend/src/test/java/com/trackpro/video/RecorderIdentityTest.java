package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.mettax.MettaConnections;
import com.trackpro.model.DeviceEntity;
import com.trackpro.security.*;
import com.trackpro.service.DeviceDirectoryService;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RecorderIdentityTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory;
    UUID device=UUID.randomUUID(),organisation=UUID.randomUUID(),actor=UUID.randomUUID();
    SingleConnectionDataSource source;JdbcTemplate jdbc;RecorderIdentityService identities;DeviceLicenceGate licences;MettaConnections connections;DeviceCommandPasswordCipher cipher;RecorderProperties properties;RecorderCommandService commands;
    @BeforeEach void setup()throws Exception{
        source=new SingleConnectionDataSource("jdbc:h2:mem:recorders_"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","",true);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE users(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,data_visible_from TIMESTAMP WITH TIME ZONE,archived_at TIMESTAMP WITH TIME ZONE,last_communication_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE security_audit_events(id UUID,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP WITH TIME ZONE,details TEXT)");
        try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V90__native_video_recorders.sql").getInputStream()){
            for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX"))jdbc.execute(sql);
        }
        jdbc.update("INSERT INTO organisations VALUES(?)",organisation);jdbc.update("INSERT INTO users VALUES(?)",actor);jdbc.update("INSERT INTO devices(id,organisation_id) VALUES(?,?)",device,organisation);
        var directory=mock(DeviceDirectoryService.class);var recorder=mock(DeviceEntity.class,RETURNS_DEEP_STUBS);when(recorder.getDeviceType()).thenReturn("Dashcam");when(recorder.getOrganisation().getId()).thenReturn(organisation);when(recorder.getSerialNo()).thenReturn("999000123456");when(directory.require(eq(device),any())).thenReturn(recorder);
        licences=mock(DeviceLicenceGate.class);connections=mock(MettaConnections.class);when(connections.online(device)).thenReturn(true);when(connections.send(eq(device),anyInt(),anyInt(),any(byte[].class))).thenReturn(CompletableFuture.completedFuture(null));
        byte[] entropy=new byte[32];new java.security.SecureRandom().nextBytes(entropy);cipher=new DeviceCommandPasswordCipher(Base64.getEncoder().encodeToString(entropy));properties=new RecorderProperties(true,5019,5020,2121,53000,53031,"camera.example.test","192.0.2.1");
        identities=new RecorderIdentityService(jdbc,directory,licences,cipher,properties,connections);
        commands=new RecorderCommandService(jdbc,identities,connections,new ObjectMapper(),new DataSourceTransactionManager(source));org.springframework.test.util.ReflectionTestUtils.setField(commands,"properties",properties);
        var principal=new TrackProUserPrincipal(actor,"commissioning@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
    }
    @AfterEach void close(){source.destroy();SecurityContextHolder.clearContext();}
    @Test void liveViewersShareOneBudgetSlotAndRevocationOrClosingEndsTheirAdmission()throws Exception{
        try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V91__video_live_sessions.sql").getInputStream()){
            for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX")&&!sql.stripLeading().startsWith("CREATE UNIQUE INDEX"))jdbc.execute(sql);
        }
        identities.enrol(device);var tokens=new VideoLiveTokens();var live=new VideoLiveSessions(jdbc,identities,new VideoLiveProperties(true,5264,8555,8888,8889,9997,"ffmpeg",1,1),tokens,new DataSourceTransactionManager(source));
        var first=live.start(device,1,"SD");assertEquals(first.id(),live.start(device,1,"SD").id());assertEquals(1,live.active().size());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->live.start(device,2,"SD"));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->live.start(device,1,"HD"));
        assertEquals(device,live.authorise(first.id(),first.token()).device());
        UUID other=UUID.randomUUID();jdbc.update("INSERT INTO users VALUES(?)",other);var principal=new TrackProUserPrincipal(other,"viewer@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
        assertThrows(com.trackpro.exception.NotFoundException.class,()->live.view(first.id(),false));
        var second=live.start(device,1,"SD");assertEquals(first.streamId(),second.streamId());assertNotEquals(first.id(),second.id());assertEquals(1,live.active().size());
        live.stop(second.id());assertTrue(live.hasViewers(first.streamId()));
        principal=new TrackProUserPrincipal(actor,"commissioning@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
        identities.enrol(device);assertThrows(com.trackpro.exception.NotFoundException.class,()->live.authorise(first.id(),first.token()));
        live.stop(first.id());assertFalse(live.hasViewers(first.streamId()));live.ended(first.streamId());assertTrue(live.active().isEmpty());
        assertNotEquals(first.streamId(),live.start(device,1,"HD").streamId());
    }
    byte[] code(){return cipher.decrypt(jdbc.queryForObject("SELECT auth_code_encrypted FROM video_recorders WHERE device_id=?",String.class,device)).getBytes(java.nio.charset.StandardCharsets.US_ASCII);}
    @Test void registrationNeedsAWindowAndAuthenticationNeedsTheIssuedCredential(){
        assertThrows(IllegalArgumentException.class,()->identities.registrationCode("999000123456"));
        identities.enrol(device);assertEquals(32,identities.registrationCode("999000123456").length());
        assertThrows(IllegalArgumentException.class,()->identities.authenticate("999000123456",new byte[32],-1));
        var identity=identities.authenticate("999000123456",code(),-1);assertEquals(device,identity.device());identities.touch(identity);
        jdbc.update("UPDATE video_recorders SET enrolment_until=? WHERE device_id=?",java.sql.Timestamp.from(Instant.now().minusSeconds(1)),device);
        assertThrows(IllegalArgumentException.class,()->identities.registrationCode("999000123456"));assertEquals(device,identities.authenticate("999000123456",code(),-1).device());
    }
    @Test void modernAuthenticationAndRotationAreBoundToTheSameDevice(){
        identities.enrol(device);byte[] previous=code();var identity=identities.authenticate("999000123456",previous,-1);
        byte[] modern=new com.trackpro.mettax.MettaCodec.Writer().u8(previous.length).bytes(previous).bytes(new byte[35]).array();assertEquals(identity,identities.authenticate("999000123456",modern,1));
        identities.enrol(device);assertThrows(IllegalArgumentException.class,()->identities.authenticate("999000123456",previous,-1));assertThrows(IllegalArgumentException.class,()->identities.validate(identity));
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM security_audit_events WHERE event_type='VIDEO_RECORDER_ENROLMENT'",Integer.class));
    }
    @Test void transferAndLicenceRevocationInvalidateTransportPermission(){
        identities.enrol(device);var identity=identities.authenticate("999000123456",code(),-1);
        jdbc.update("UPDATE devices SET data_visible_from=? WHERE id=?",java.sql.Timestamp.from(Instant.now()),device);assertThrows(IllegalArgumentException.class,()->identities.validate(identity));
        jdbc.update("UPDATE devices SET data_visible_from=NULL WHERE id=?",device);
        doThrow(new org.springframework.security.access.AccessDeniedException("licence expired")).when(licences).require(device,"video");assertThrows(org.springframework.security.access.AccessDeniedException.class,()->identities.validate(identity));
    }
    @Test void commandRetriesDoNotResendAndDeviceAcknowledgementsDecideTheOutcome(){
        identities.enrol(device);var json=new ObjectMapper();UUID request=UUID.randomUUID();var first=commands.send(device,"capabilities",json.createObjectNode(),request);assertEquals("SENT",first.status());assertEquals(first.id(),commands.send(device,"capabilities",json.createObjectNode(),request).id());verify(connections,times(1)).send(eq(device),eq(0x9003),anyInt(),any(byte[].class));
        var identity=identities.authenticate("999000123456",code(),-1);commands.acknowledge(identity,new com.trackpro.mettax.MettaCodec.Writer().u16(first.sequence()).u16(first.messageId()).u8(0).array());assertEquals("ACCEPTED",commands.history(device,10,0).get(0).status());
        commands.capabilities(identity,new byte[]{6,1,0,1,0,80,1,98,1,32});assertEquals("COMPLETED",commands.history(device,10,0).get(0).status());assertEquals(32,jdbc.queryForObject("SELECT max_video_channels FROM video_recorders WHERE device_id=?",Integer.class,device));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->commands.send(device,"terminalControl",json.createObjectNode().put("control",4),request));
    }
    @Test void attachmentAdmissionIsDurableAndAReplayKeepsTheSameMediaIdentity()throws Exception{
        identities.enrol(device);var json=new ObjectMapper();UUID request=UUID.randomUUID();String identifier="00112233445566778899aabbccdd01ff";
        commands.send(device,"attachments",json.createObjectNode().put("identifierHex",identifier).put("host","untrusted.example"),request);
        var arguments=json.readTree(commands.history(device,10,0).get(0).arguments());assertEquals("camera.example.test",arguments.path("host").asText());assertEquals(5020,arguments.path("tcpPort").asInt());
        var local=new com.trackpro.mettax.MettaFiles(directory.toString(),json);var catalogue=mock(VideoMediaCatalogue.class);var admission=new RecorderAttachmentAdmission(jdbc,identities,json,new DataSourceTransactionManager(source),local,catalogue);
        Map<String,Object> manifest=Map.of("alertNumber",request.toString().replace("-",""),"identifierHex",identifier,"files",List.of(Map.of("name","alarm.jpg","size",4L)));
        var excessive=new HashMap<>(manifest);excessive.put("files",List.of(Map.of("name","alarm.jpg","size",4L),Map.of("name","extra.jpg","size",4L)));assertThrows(IllegalArgumentException.class,()->admission.authorize("999000123456",excessive));
        var grant=admission.authorize("999000123456",manifest);var file=admission.begin(grant,"alarm.jpg",4,0);
        assertThrows(IllegalArgumentException.class,()->admission.begin(grant,"alarm.jpg",4,0));
        var upload=local.beginBound(device,"alarm.jpg",0,4,file.id(),organisation,null);local.chunk(upload,"alarm.jpg",0,new byte[]{1,2,3,4});local.completion(upload,"alarm.jpg",0,4);admission.received(grant,file);
        var replay=admission.begin(admission.authorize("999000123456",manifest),"alarm.jpg",4,0);assertTrue(replay.received());assertEquals(file.id(),replay.id());
        assertThrows(IllegalArgumentException.class,()->admission.begin(grant,"alarm.jpg",5,0));
        var changed=new HashMap<>(manifest);changed.put("files",List.of(Map.of("name","alarm.jpg","size",5L)));assertThrows(IllegalArgumentException.class,()->admission.authorize("999000123456",changed));
        identities.enrol(device);assertThrows(IllegalArgumentException.class,()->admission.renew(grant,replay));
    }
    @Test void recordingCredentialsAreBoundedAndDuplicateFtpTransfersDoNotConsumeQuotaTwice()throws Exception{
        identities.enrol(device);var json=new ObjectMapper();var local=new com.trackpro.mettax.MettaFiles(directory.toString(),json);var catalogue=mock(VideoMediaCatalogue.class);
        var recording=new RecorderRecordingService(jdbc,identities,commands,properties,local,catalogue,new DataSourceTransactionManager(source));UUID request=UUID.randomUUID();
        recording.request(device,request,json.createObjectNode().put("maxBytes",4));var identity=identities.transport(device);String password=identities.uploadPassword(identity,request),user=request.toString().replace("-","");
        assertFalse(commands.history(device,10,0).get(0).arguments().contains(password));assertThrows(IllegalArgumentException.class,()->recording.authorize(user,"0".repeat(48)));
        var grant=recording.authorize(user,password);assertThrows(IllegalArgumentException.class,()->recording.open(grant,"../escape.mp4"));var allowance=recording.open(grant,"clip.mp4");assertThrows(IllegalArgumentException.class,()->recording.open(grant,"other.mp4"));
        var spool=directory.resolve("recorder-spool");java.nio.file.Files.createDirectories(spool);var original=java.nio.file.Files.createTempFile(spool,"recording-",".part");java.nio.file.Files.write(original,new byte[]{1,2,3,4});UUID media=recording.complete(grant,allowance,original);
        assertArrayEquals(new byte[]{1,2,3,4},java.nio.file.Files.readAllBytes(local.path(device,media)));assertEquals(4,jdbc.queryForObject("SELECT received_bytes FROM video_recording_requests WHERE id=?",Integer.class,request));
        var retry=recording.open(grant,"clip.mp4");var copy=java.nio.file.Files.createTempFile(spool,"recording-",".part");java.nio.file.Files.write(copy,new byte[]{1,2,3,4});assertEquals(media,recording.complete(grant,retry,copy));
        assertEquals(1,jdbc.queryForObject("SELECT received_files FROM video_recording_requests WHERE id=?",Integer.class,request));assertThrows(IllegalArgumentException.class,()->recording.open(grant,"other.mp4"));
        var altered=recording.open(grant,"clip.mp4");java.nio.file.Files.write(copy,new byte[]{1,2,3,9});assertThrows(IllegalArgumentException.class,()->recording.complete(grant,altered,copy));recording.release(altered);
        identities.enrol(device);assertThrows(IllegalArgumentException.class,()->recording.authorize(user,password));
    }
    @Test void pausedAndCancelledRequestsRefuseUploadsEvenWhenTheRecorderIsOffline(){
        identities.enrol(device);var local=new com.trackpro.mettax.MettaFiles(directory.toString(),new ObjectMapper());var recording=new RecorderRecordingService(jdbc,identities,commands,properties,local,mock(VideoMediaCatalogue.class),new DataSourceTransactionManager(source));UUID request=UUID.randomUUID();
        recording.request(device,request,new ObjectMapper().createObjectNode().put("maxBytes",100));String user=request.toString().replace("-",""),password=identities.uploadPassword(identities.transport(device),request);
        assertEquals("PAUSED",recording.control(device,request,UUID.randomUUID(),0).receiverState());assertThrows(IllegalArgumentException.class,()->recording.authorize(user,password));
        assertEquals("PENDING",recording.control(device,request,UUID.randomUUID(),1).receiverState());assertNotNull(recording.authorize(user,password));when(connections.online(device)).thenReturn(false);
        var cancelled=recording.control(device,request,UUID.randomUUID(),2);assertEquals("CANCELLED",cancelled.receiverState());assertNull(cancelled.command());assertThrows(IllegalArgumentException.class,()->recording.authorize(user,password));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->recording.control(device,request,UUID.randomUUID(),1));
    }
}
