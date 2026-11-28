package com.trackpro.video;

import java.io.*;
import java.nio.file.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Original files remain durable until the remote copy is verified and its catalogue receipt commits. */
@Service
public class VideoMediaWorker implements AutoCloseable {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(VideoMediaWorker.class);
    private final java.util.concurrent.ExecutorService io=java.util.concurrent.Executors.newFixedThreadPool(2,r->{var thread=new Thread(r,"video-evidence-io");thread.setDaemon(true);return thread;});
    private final java.util.concurrent.atomic.AtomicBoolean uploading=new java.util.concurrent.atomic.AtomicBoolean(),purging=new java.util.concurrent.atomic.AtomicBoolean();
    @org.springframework.beans.factory.annotation.Autowired private VideoLocalMigration migration;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private VideoRetentionSchedule retentionSchedule;
    @org.springframework.beans.factory.annotation.Value("${VIDEO_RETENTION_MAX_DELETES:10000}") private int retentionMaxDeletes=10000;
    @org.springframework.beans.factory.annotation.Value("${VIDEO_RETENTION_BATCH_SECONDS:300}") private int retentionBatchSeconds=300;
    private final java.util.function.LongSupplier nanoTime;
    private final VideoStorage storage;private final VideoLocalFiles local;private final VideoMediaCatalogue catalogue;
    @org.springframework.beans.factory.annotation.Autowired
    public VideoMediaWorker(VideoStorage storage,VideoLocalFiles local,VideoMediaCatalogue catalogue){this(storage,local,catalogue,System::nanoTime);}
    VideoMediaWorker(VideoStorage storage,VideoLocalFiles local,VideoMediaCatalogue catalogue,java.util.function.LongSupplier nanoTime){this.storage=storage;this.local=local;this.catalogue=catalogue;this.nanoTime=nanoTime;}
    @jakarta.annotation.PostConstruct void validateRetention(){if(retentionMaxDeletes<1||retentionMaxDeletes>100000||retentionBatchSeconds<5||retentionBatchSeconds>300)throw new IllegalArgumentException("Video retention batches require 1-100000 objects and 5-300 seconds");}
    public boolean uploadOne(){
        if(!storage.configured())return false;
        var row=catalogue.claimUpload();if(row==null)return false;
        try{
            var file=local.read(row.device(),row.id());
            if(file.bytes()!=row.bytes())throw new IOException("Local evidence size changed");
            String checksum=VideoStorage.sha256(local.path(row.device(),row.id()));catalogue.checksum(row,checksum);
            var uploaded=storage.upload(row.key(),local.path(row.device(),row.id()),row.contentType(),checksum,()->catalogue.renew(row));
            if(uploaded.bytes()!=row.bytes()||!checksum.equals(uploaded.sha256()))throw new IOException("Uploaded media integrity receipt mismatch");
            if(catalogue.stored(row,checksum))cleanup(catalogue.find(row.id()).orElseThrow());
        }catch(Exception failure){catalogue.uploadFailed(row,failure);}
        return true;
    }
    private void cleanup(VideoMediaCatalogue.Row row){
        try{
            Path path=local.path(row.device(),row.id());
            if(Files.exists(path)){
                var file=local.read(row.device(),row.id());
                if(row.sha256()==null||!row.sha256().equals(VideoStorage.sha256(path)))throw new IOException("Local evidence changed before cleanup");
                local.removeVerified(file);
            }
            catalogue.cleaned(row.id());
        }catch(IOException|RuntimeException ignored){/* The durable cleanup flag makes the next pass retry without re-uploading. */}
    }
    public void cleanupStored(){catalogue.cleanupRows().forEach(this::cleanup);}
    @Scheduled(initialDelayString="${trackpro.video.upload-initial-ms:30000}",fixedDelayString="${trackpro.video.upload-interval-ms:5000}")
    public void drain(){if(!storage.configured()||!uploading.compareAndSet(false,true))return;io.execute(()->{try{migration.scan(100);for(int i=0;i<4;i++)if(!uploadOne())break;catalogue.cleanupRows().forEach(this::cleanup);}catch(Exception failure){log.warn("Video evidence processing deferred ({})",failure.getClass().getSimpleName());}finally{uploading.set(false);}});}
    private enum Purge { EMPTY,DELETED,FAILED }
    private Purge purge(){
        if(!storage.configured())return Purge.EMPTY;
        var row=catalogue.claimDelete();if(row==null)return Purge.EMPTY;
        try{storage.delete(row.key());catalogue.deleted(row);return Purge.DELETED;}
        catch(RuntimeException failure){catalogue.deleteFailed(row,failure);return Purge.FAILED;}
    }
    public boolean purgeOne(){return purge()!=Purge.EMPTY;}
    record RetentionBatch(int deleted,int failed,boolean more,boolean interruptedOrCircuit){}
    RetentionBatch retentionBatch(){
        long deadline=nanoTime.getAsLong()+java.util.concurrent.TimeUnit.SECONDS.toNanos(retentionBatchSeconds);int deleted=0,failed=0,consecutive=0;
        for(int n=0;n<retentionMaxDeletes;n++){
            if(Thread.currentThread().isInterrupted())return new RetentionBatch(deleted,failed,true,true);
            if(nanoTime.getAsLong()>=deadline)break;var result=purge();if(result==Purge.EMPTY)return new RetentionBatch(deleted,failed,catalogue.hasDeleteBacklog(),false);
            if(result==Purge.DELETED){deleted++;consecutive=0;}else{failed++;if(++consecutive>=3)return new RetentionBatch(deleted,failed,true,true);}
        }return new RetentionBatch(deleted,failed,catalogue.hasDeleteBacklog(),false);
    }
    private void continueRetention(){
        if(!storage.configured()||!purging.compareAndSet(false,true))return;
        io.execute(()->{VideoRetentionSchedule.Sweep sweep=null;try{if(retentionSchedule!=null){sweep=retentionSchedule.claim(java.time.Instant.now());if(sweep==null)return;}var batch=retentionBatch();if(sweep!=null)retentionSchedule.finish(sweep,batch.more(),batch.failed()>0||batch.interruptedOrCircuit(),java.time.Instant.now());}catch(RuntimeException failure){log.warn("Video retention deferred ({})",failure.getClass().getSimpleName());}finally{purging.set(false);}});
    }
    @Scheduled(cron="${trackpro.video.retention-cron:0 30 3 * * *}",zone="Africa/Lagos")
    public void retention(){if(!storage.configured())return;if(retentionSchedule!=null)retentionSchedule.request(java.time.LocalDate.now(java.time.ZoneId.of("Africa/Lagos")),java.time.Instant.now());continueRetention();}
    @Scheduled(initialDelay=90000,fixedDelay=300000)
    public void retentionContinuation(){if(retentionSchedule==null||!storage.configured())return;var now=java.time.ZonedDateTime.now(java.time.ZoneId.of("Africa/Lagos"));var due=now.toLocalTime().isBefore(java.time.LocalTime.of(3,30))?now.toLocalDate().minusDays(1):now.toLocalDate();retentionSchedule.request(due,now.toInstant());continueRetention();}
    @jakarta.annotation.PreDestroy public void close(){io.shutdownNow();}
}
