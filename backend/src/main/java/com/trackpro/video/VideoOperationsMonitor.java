package com.trackpro.video;

import java.net.*;
import java.time.Instant;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Private-service checks run on a dedicated executor, independently of tracking schedulers. */
@Component
public class VideoOperationsMonitor implements AutoCloseable {
    @Value("${trackpro.mettax.upload-directory:./uploads/mettax}") private String uploadDirectory="./uploads/mettax";
    private final VideoOperationsService operations;private final VideoStorage storage;private final RecorderProperties recorder;private final VideoLiveProperties live;private final ObjectProvider<VideoLiveHealth> media;private final StringRedisTemplate redis;private final JdbcTemplate jdbc;private final boolean enabled;
    private final AtomicBoolean active=new AtomicBoolean();private final ExecutorService executor=Executors.newSingleThreadExecutor(task->{var thread=new Thread(task,"video-operations-monitor");thread.setDaemon(true);return thread;});
    public VideoOperationsMonitor(VideoOperationsService operations,VideoStorage storage,RecorderProperties recorder,VideoLiveProperties live,ObjectProvider<VideoLiveHealth> media,StringRedisTemplate redis,JdbcTemplate jdbc,@Value("${VIDEO_HEALTH_ENABLED:true}") boolean enabled){this.operations=operations;this.storage=storage;this.recorder=recorder;this.live=live;this.media=media;this.redis=redis;this.jdbc=jdbc;this.enabled=enabled;}
    private interface Check{boolean healthy()throws Exception;}
    private void check(String name,String success,String failure,Check action){boolean healthy;try{healthy=action.healthy();}catch(Exception unavailable){healthy=false;}operations.record(name,healthy,healthy?success:failure,Instant.now());}
    private void review(String name,String success,String failure,Check action){boolean healthy;try{healthy=action.healthy();}catch(Exception unavailable){healthy=false;}operations.record(name,healthy,healthy?success:failure,Instant.now(),false);}
    private static boolean listening(int port){try(var socket=new Socket()){socket.connect(new InetSocketAddress("127.0.0.1",port),750);return true;}catch(java.io.IOException unavailable){return false;}}
    void runChecks(){
        check("storage","AVAILABLE","Storage or playback signer unavailable",()->"AVAILABLE".equals(storage.health().state()));
        check("redis","PONG","Redis did not return PONG",()->"PONG".equals(redis.execute((RedisCallback<String>)connection->connection.ping())));
        check("storage_disk","CAPACITY_AVAILABLE","Evidence volume is at least 85 percent used",()->{var path=java.nio.file.Path.of(uploadDirectory).toAbsolutePath();while(path!=null&&!java.nio.file.Files.exists(path))path=path.getParent();if(path==null)return false;var disk=java.nio.file.Files.getFileStore(path);return disk.getTotalSpace()>0&&(double)disk.getUsableSpace()/disk.getTotalSpace()>.15;});
        if(recorder.enabled()){check("recorder_control","LISTENING","Recorder control listener unavailable",()->listening(recorder.controlPort()));check("alarm_attachments","LISTENING","Alarm attachment listener unavailable",()->listening(recorder.attachmentPort()));check("recording_ftp","LISTENING","Recording FTP listener unavailable",()->listening(recorder.ftpPort()));}
        if(live.enabled()){check("media_ingress","LISTENING","Video ingress listener unavailable",()->listening(live.ingressPort()));check("private_media","AVAILABLE","Private media service unavailable",()->{var health=media.getIfAvailable();return health!=null&&"UP".equals(health.health().getStatus().getCode());});}
        String scope=" FROM video_media m JOIN devices d ON d.id=m.device_id WHERE m.deleted_at IS NULL AND m.organisation_id=d.organisation_id AND (d.data_visible_from IS NULL OR coalesce(m.captured_at,m.received_at)>=d.data_visible_from)";
        check("evidence_upload","QUEUE_HEALTHY","Evidence upload backlog requires review",()->jdbc.queryForObject("SELECT count(*)"+scope+" AND m.upload_state IN ('PENDING','RETRY','UPLOADING') AND m.created_at<?",Long.class,java.sql.Timestamp.from(Instant.now().minusSeconds(1800)))==0);
        check("evidence_processing","QUEUE_HEALTHY","Evidence conversion backlog requires review",()->jdbc.queryForObject("SELECT count(*)"+scope+" AND (m.legal_hold=true OR m.expires_at>CURRENT_TIMESTAMP) AND m.source_media_id IS NULL AND m.upload_state='STORED' AND ((m.processing_state IN ('PENDING','RETRY','PROCESSING') AND m.next_process_at<?) OR (m.processing_state='REVIEW' AND m.process_error IN ('IOException','IllegalStateException')))",Long.class,java.sql.Timestamp.from(Instant.now().minusSeconds(1800)))==0);
        check("evidence_retention","QUEUE_HEALTHY","Evidence retention deletion requires review",()->jdbc.queryForObject("SELECT count(*) FROM video_media WHERE deleted_at IS NULL AND legal_hold=false AND upload_state IN ('STORED','DELETING') AND expires_at<? AND delete_attempts>=3 AND last_delete_error IS NOT NULL",Long.class,java.sql.Timestamp.from(Instant.now().minusSeconds(86400)))==0);
        review("evidence_recovery","QUEUE_HEALTHY","Derived evidence recovery requires review",()->jdbc.queryForObject("SELECT count(*) FROM video_recovery_issues WHERE resolved_at IS NULL",Long.class)==0);
    }
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=60000,fixedDelay=60000)
    public void tick(){if(!enabled||!storage.required()&&!recorder.enabled()&&!live.enabled()||!active.compareAndSet(false,true))return;executor.execute(()->{try{runChecks();for(int n=0;n<10;n++)if(!operations.deliverOne())break;}catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(VideoOperationsMonitor.class).warn("Video operations check deferred ({})",unavailable.getClass().getSimpleName());}finally{active.set(false);}});}
    @Override @jakarta.annotation.PreDestroy public void close(){executor.shutdownNow();}
}
