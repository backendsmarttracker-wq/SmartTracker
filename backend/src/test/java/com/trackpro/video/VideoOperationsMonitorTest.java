package com.trackpro.video;

import java.time.Instant;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoOperationsMonitorTest {
    RecordingResourceStoreTest db;VideoOperationsMonitor monitor;
    @BeforeEach void setup()throws Exception{db=new RecordingResourceStoreTest();db.setup();try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V95__video_operations.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())db.jdbc.execute(sql);}}
    @AfterEach void close(){if(monitor!=null)monitor.close();db.close();}
    @SuppressWarnings("unchecked")
    @Test void redisPongAndPrivateStorageAreCheckedWithoutSendingEmailsOrExposingCredentials(){
        var operations=mock(VideoOperationsService.class);var storage=mock(VideoStorage.class);when(storage.health()).thenReturn(new VideoStorage.Health(true,"AVAILABLE"));var redis=mock(StringRedisTemplate.class);when(redis.execute(any(RedisCallback.class))).thenReturn("PONG");
        monitor=new VideoOperationsMonitor(operations,storage,new RecorderProperties(false,5019,5020,2121,53000,53031,"example.test","192.0.2.1"),new VideoLiveProperties(false,5264,8555,8888,8889,9997,"ffmpeg",2,2),mock(ObjectProvider.class),redis,db.jdbc,true);monitor.runChecks();
        verify(operations).record(eq("redis"),eq(true),eq("PONG"),any(Instant.class));verify(operations).record(eq("storage"),eq(true),eq("AVAILABLE"),any(Instant.class));verify(operations).record(eq("evidence_recovery"),eq(true),eq("QUEUE_HEALTHY"),any(Instant.class),eq(false));verify(operations,never()).deliverOne();
    }
}
