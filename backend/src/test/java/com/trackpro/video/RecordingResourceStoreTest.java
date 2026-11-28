package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.mettax.*;
import com.trackpro.security.*;
import java.time.*;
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

class RecordingResourceStoreTest {
    SingleConnectionDataSource source;JdbcTemplate jdbc;ObjectMapper json=new ObjectMapper();RecorderIdentityService identities;RecorderCommandService commands;RecordingResourceStore resources;
    UUID device=UUID.randomUUID(),organisation=UUID.randomUUID(),actor=UUID.randomUUID();RecorderIdentityService.Identity identity;
    @BeforeEach void setup()throws Exception{
        source=new SingleConnectionDataSource("jdbc:h2:mem:recording_resources_"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","",true);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE organisations(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE users(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,organisation_id UUID,data_visible_from TIMESTAMP WITH TIME ZONE,device_type VARCHAR(40))");jdbc.execute("CREATE TABLE dashcam_events(id UUID PRIMARY KEY,device_id UUID,event_time TIMESTAMP WITH TIME ZONE,event_type VARCHAR(64),severity VARCHAR(32))");jdbc.execute("CREATE TABLE device_alerts(id UUID PRIMARY KEY)");jdbc.execute("CREATE TABLE security_audit_events(id UUID,event_type VARCHAR(80),actor_id UUID,subject_id UUID,occurred_at TIMESTAMP WITH TIME ZONE,details TEXT)");
        for(String migration:List.of("V89__private_video_media.sql","V90__native_video_recorders.sql","V91__video_live_sessions.sql","V92__video_evidence_processing.sql"))try(var input=new org.springframework.core.io.ClassPathResource("db/migration/"+migration).getInputStream()){
            for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX")&&!sql.stripLeading().startsWith("CREATE UNIQUE INDEX"))jdbc.execute(sql);
        }
        jdbc.execute("ALTER TABLE video_recording_requests ADD COLUMN IF NOT EXISTS event_id UUID");jdbc.execute("ALTER TABLE video_recording_requests ADD COLUMN IF NOT EXISTS retention_class VARCHAR(12)");jdbc.execute("ALTER TABLE video_recording_requests ADD COLUMN IF NOT EXISTS captured_at TIMESTAMP WITH TIME ZONE");
        jdbc.update("INSERT INTO organisations VALUES(?)",organisation);jdbc.update("INSERT INTO users VALUES(?)",actor);jdbc.update("INSERT INTO devices(id,organisation_id,device_type) VALUES(?,?,'Dashcam')",device,organisation);jdbc.update("INSERT INTO video_recorders(device_id,organisation_id,terminal_id,auth_code_encrypted,enrolment_until,max_video_channels) VALUES(?,?,'999000123456','test-only',CURRENT_TIMESTAMP,32)",device,organisation);
        identities=mock(RecorderIdentityService.class);identity=new RecorderIdentityService.Identity(device,organisation,"999000123456",1,null);when(identities.require(eq(device),any())).thenAnswer(call->identity);
        var connections=mock(MettaConnections.class);when(connections.online(device)).thenReturn(true);when(connections.send(eq(device),anyInt(),anyInt(),any(byte[].class))).thenReturn(CompletableFuture.completedFuture(null));
        var transactions=new DataSourceTransactionManager(source);commands=new RecorderCommandService(jdbc,identities,connections,json,transactions);org.springframework.test.util.ReflectionTestUtils.setField(commands,"deviceTimezone","UTC");resources=new RecordingResourceStore(jdbc,identities,json,transactions,"UTC");
        org.springframework.test.util.ReflectionTestUtils.setField(commands,"properties",new RecorderProperties(true,5019,5020,2121,53000,53031,"example.test","192.0.2.1"));
        var principal=new TrackProUserPrincipal(actor,"recordings@example.test","",true,List.of("ADMIN"));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
    }
    @AfterEach void close(){source.destroy();SecurityContextHolder.clearContext();}
    RecorderCommandService.Result query(){return commands.send(device,"recordings",json.createObjectNode().put("channel",1).put("startTime","2026-11-28T12:00:00").put("endTime","2026-11-28T13:00:00"),UUID.randomUUID());}
    byte[] reply(int sequence,int total,byte[] item){return new MettaCodec.Writer().u16(sequence).u32(total).bytes(item).array();}
    @Test void partialReportsAccumulateIdempotentlyAndKeepTheActualResourceList(){
        var query=query();byte[] first=reply(query.sequence(),2,RecordingResourcesTest.item(1,"2026-11-28T12:10:00","2026-11-28T12:11:00",100));
        assertEquals("ACCEPTED",resources.accept(identity,first).state());var id=resources.page(device,query.id(),10,0).content().get(0).id();assertEquals(1,resources.accept(identity,first).received());assertEquals(id,resources.page(device,query.id(),10,0).content().get(0).id());
        assertEquals("COMPLETED",resources.accept(identity,reply(query.sequence(),2,RecordingResourcesTest.item(1,"2026-11-28T12:20:00","2026-11-28T12:21:00",200))).state());
        var page=resources.page(device,query.id(),10,0);assertEquals(2,page.receivedTotal());assertEquals(2,page.reportedTotal());assertEquals(2,page.content().size());assertEquals("COMPLETED",page.state());assertEquals(200,page.content().get(0).size());
    }
    @Test void unexpectedChannelsAndPreAssignmentResourcesAreRejectedWithoutStoringThem(){
        var query=query();assertEquals("REJECTED",resources.accept(identity,reply(query.sequence(),1,RecordingResourcesTest.item(2,"2026-11-28T12:10:00","2026-11-28T12:11:00",100))).state());assertEquals(0,resources.page(device,query.id(),10,0).content().size());
        identity=new RecorderIdentityService.Identity(device,organisation,"999000123456",1,Instant.parse("2026-11-28T12:00:00Z"));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->commands.send(device,"recordings",json.createObjectNode().put("channel",1),UUID.randomUUID()));
        query=query();assertEquals("REJECTED",resources.accept(identity,reply(query.sequence(),1,RecordingResourcesTest.item(1,"2026-11-28T11:59:00","2026-11-28T12:01:00",100))).state());assertEquals(0,resources.page(device,query.id(),10,0).receivedTotal());
    }
    @Test void changingTotalsOrCrossAccountReadsCannotMakeAnIncompleteListLookComplete(){
        var query=query();resources.accept(identity,reply(query.sequence(),2,RecordingResourcesTest.item(1,"2026-11-28T12:10:00","2026-11-28T12:11:00",100)));
        assertEquals("REJECTED",resources.accept(identity,reply(query.sequence(),3,RecordingResourcesTest.item(1,"2026-11-28T12:20:00","2026-11-28T12:21:00",200))).state());
        assertEquals(1,resources.page(device,query.id(),10,0).receivedTotal());identity=new RecorderIdentityService.Identity(device,UUID.randomUUID(),"999000123456",1,null);assertThrows(com.trackpro.exception.NotFoundException.class,()->resources.page(device,query.id(),10,0));
    }
    @Test void delayedResourcesUseTheCommandClockSnapshotForStorageAndOwnershipChecks(){
        var query=query();var args=json.createObjectNode().put("channel",1).put("startTime","2026-11-28T12:00:00").put("endTime","2026-11-28T13:00:00");args.putObject("_clock").put("timezone","Africa/Lagos").put("offsetMillis",7200000).put("confirmed",true).put("startTime","2026-11-28T13:00:00Z").put("endTime","2026-11-28T14:00:00Z");jdbc.update("UPDATE video_recorder_commands SET arguments=? WHERE id=?",args.toString(),query.id());
        jdbc.update("UPDATE video_recorder_commands SET created_at=? WHERE id=?",java.sql.Timestamp.from(Instant.parse("2026-11-28T13:01:00Z")),query.id());identity=new RecorderIdentityService.Identity(device,organisation,"999000123456",1,Instant.parse("2026-11-28T13:00:00Z"));assertEquals("COMPLETED",resources.accept(identity,reply(query.sequence(),1,RecordingResourcesTest.item(1,"2026-11-28T12:10:00","2026-11-28T12:11:00",100))).state());
        assertEquals(Instant.parse("2026-11-28T13:10:00Z"),resources.page(device,query.id(),10,0).content().get(0).start());
    }
}
