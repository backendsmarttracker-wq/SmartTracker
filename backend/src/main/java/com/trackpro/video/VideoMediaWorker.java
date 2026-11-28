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
    private final VideoStorage storage;private final VideoLocalFiles local;private final VideoMediaCatalogue catalogue;
    public VideoMediaWorker(VideoStorage storage,VideoLocalFiles local,VideoMediaCatalogue catalogue){this.storage=storage;this.local=local;this.catalogue=catalogue;}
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
    public boolean purgeOne(){
        if(!storage.configured())return false;
        var row=catalogue.claimDelete();if(row==null)return false;
        try{storage.delete(row.key());catalogue.deleted(row);}
        catch(RuntimeException failure){catalogue.deleteFailed(row,failure);}
        return true;
    }
    @Scheduled(cron="${trackpro.video.retention-cron:0 30 3 * * *}",zone="Africa/Lagos")
    public void retention(){if(!storage.configured()||!purging.compareAndSet(false,true))return;io.execute(()->{try{for(int i=0;i<100;i++)if(!purgeOne())break;}catch(RuntimeException failure){log.warn("Video retention deferred ({})",failure.getClass().getSimpleName());}finally{purging.set(false);}});}
    @jakarta.annotation.PreDestroy public void close(){io.shutdownNow();}
}
