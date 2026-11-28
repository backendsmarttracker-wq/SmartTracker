package com.trackpro.video;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class VideoStreamStopsTest {
    RecordingResourceStoreTest db; VideoStreamStops stops; UUID stream;
    @BeforeEach void setup()throws Exception {
        db=new RecordingResourceStoreTest();db.setup();
        try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V97__video_driver_communication.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX")&&!sql.stripLeading().startsWith("CREATE UNIQUE INDEX"))db.jdbc.execute(sql);}
        when(db.identities.transport(db.device)).thenAnswer(call->db.identity);stream=UUID.randomUUID();
        db.jdbc.update("INSERT INTO video_live_streams(id,device_id,organisation_id,credential_version,channel,quality,state) VALUES(?,?,?,?,1,'SD','STOPPED')",stream,db.device,db.organisation,1);
        stops=service();stops.prepare(new VideoLiveSessions.Stream(stream,db.device,db.organisation,1,1,"SD","STOPPED",0,null,null,null));
    }
    VideoStreamStops service(){return new VideoStreamStops(db.jdbc,db.identities,db.commands,db.json,new VideoLiveProperties(true,5264,8555,8888,8889,9997,"ffmpeg",2,2),new DataSourceTransactionManager(db.source));}
    @AfterEach void close(){db.close();}
    @Test void restartRetainsStopAndDoesNotReleaseChannelBeforeAcknowledgement(){
        stops.dispatch(stream);assertTrue(stops.pending(db.identity,1));UUID command=db.jdbc.queryForObject("SELECT command_id FROM video_stream_stop_requests WHERE stream_id=?",UUID.class,stream);assertNotNull(command);
        stops=service();db.jdbc.update("UPDATE video_recorder_commands SET status='COMPLETED' WHERE id=?",command);db.jdbc.update("UPDATE video_stream_stop_requests SET next_at=CURRENT_TIMESTAMP WHERE stream_id=?",stream);stops.dispatch(stream);
        assertFalse(stops.pending(db.identity,1));assertEquals("ACKNOWLEDGED",db.jdbc.queryForObject("SELECT state FROM video_stream_stop_requests WHERE stream_id=?",String.class,stream));assertEquals(1,db.jdbc.queryForObject("SELECT count(*) FROM video_recorder_commands",Integer.class));
    }
    @Test void playbackStopUsesOnlyPlaybackFields(){db.jdbc.update("UPDATE video_stream_stop_requests SET playback=true WHERE stream_id=?",stream);stops.dispatch(stream);assertEquals(0x9202,db.jdbc.queryForObject("SELECT message_id FROM video_recorder_commands",Integer.class));}
    @Test void changedOwnerCancelsOldStopWithoutSendingCommand(){
        db.identity=new RecorderIdentityService.Identity(db.device,UUID.randomUUID(),"999000123456",2,null);stops.dispatch(stream);assertEquals("CANCELLED",db.jdbc.queryForObject("SELECT state FROM video_stream_stop_requests WHERE stream_id=?",String.class,stream));assertEquals(0,db.jdbc.queryForObject("SELECT count(*) FROM video_recorder_commands",Integer.class));
    }
}
