package com.trackpro.video;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoPlaybackAdmissionTest {
    RecordingResourceStoreTest db;VideoLiveSessions sessions;UUID resource;
    @BeforeEach void setup()throws Exception{
        db=new RecordingResourceStoreTest();db.setup();var query=db.query();db.resources.accept(db.identity,db.reply(query.sequence(),1,RecordingResourcesTest.item(1,"2026-11-28T12:10:00","2026-11-28T12:11:00",100)));resource=db.resources.page(db.device,query.id(),10,0).content().get(0).id();
        sessions=new VideoLiveSessions(db.jdbc,db.identities,new VideoLiveProperties(true,5264,8555,8888,8889,9997,"ffmpeg",2,2),new VideoLiveTokens(),new DataSourceTransactionManager(db.source));
    }
    @AfterEach void close(){db.close();}
    @Test void playbackAndLiveCannotShareOneRecorderChannelAndTheSameRecordingCanShareViewers(){
        var view=sessions.playback(db.device,resource,"SD");assertEquals(view.id(),sessions.playback(db.device,resource,"SD").id());var stream=sessions.get(view.streamId());assertEquals(resource,stream.playback().resource());assertEquals(Instant.parse("2026-11-28T12:10:00Z"),stream.playback().start());
        assertThrows(com.trackpro.exception.BadRequestException.class,()->sessions.start(db.device,1,"SD"));assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM video_live_streams",Integer.class));
    }
    @Test void missingCrossAccountAndPreAssignmentRecordingsCannotOpenAViewingAdmission(){
        assertThrows(com.trackpro.exception.NotFoundException.class,()->sessions.playback(db.device,UUID.randomUUID(),"SD"));
        db.identity=new RecorderIdentityService.Identity(db.device,UUID.randomUUID(),"999000123456",1,null);assertThrows(com.trackpro.exception.NotFoundException.class,()->sessions.playback(db.device,resource,"SD"));
        db.identity=new RecorderIdentityService.Identity(db.device,db.organisation,"999000123456",1,Instant.parse("2026-11-28T12:10:01Z"));assertThrows(com.trackpro.exception.NotFoundException.class,()->sessions.playback(db.device,resource,"SD"));assertEquals(0,db.jdbc.queryForObject("SELECT count(*) FROM video_live_streams",Integer.class));
    }
    @Test void playbackControlCannotMoveAnotherOperatorsSharedRecording(){
        var view=sessions.playback(db.device,resource,"SD");UUID other=UUID.randomUUID();db.jdbc.update("INSERT INTO users VALUES(?)",other);db.jdbc.update("INSERT INTO video_live_viewers(id,stream_id,actor_id,expires_at) VALUES(?,?,?,?)",UUID.randomUUID(),view.streamId(),other,java.sql.Timestamp.from(Instant.now().plusSeconds(30)));
        assertThrows(com.trackpro.exception.BadRequestException.class,()->sessions.playbackControl(view.id()));
    }
}
