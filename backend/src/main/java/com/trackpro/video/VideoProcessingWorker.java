package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;

/** One leased evidence conversion globally; original verified objects remain untouched. */
@Service
public class VideoProcessingWorker implements AutoCloseable {
    private final VideoStorage storage;private final VideoProcessingCatalogue catalogue;private final VideoDerivedFiles files;private final VideoEvidenceTranscoder transcode;private final VideoProcessingProperties properties;private final ObjectMapper json;
    private final AtomicBoolean active=new AtomicBoolean();private final ExecutorService executor=Executors.newSingleThreadExecutor(task->{var thread=new Thread(task,"video-evidence-processing");thread.setDaemon(true);return thread;});
    public VideoProcessingWorker(VideoStorage storage,VideoProcessingCatalogue catalogue,VideoDerivedFiles files,VideoEvidenceTranscoder transcode,VideoProcessingProperties properties,ObjectMapper json){this.storage=storage;this.catalogue=catalogue;this.files=files;this.transcode=transcode;this.properties=properties;this.json=json;}
    public boolean processOne(){
        if(!properties.enabled()||!storage.configured())return false;var job=catalogue.claim();if(job==null)return false;Path directory=null;
        try{
            if(job.source().bytes()>VideoEvidenceTranscoder.MAX_INPUT)throw new VideoEvidenceTranscoder.Review("Original retained; evidence exceeds the conversion size limit");directory=files.work(job.lease());Path input=directory.resolve("source.data");long bytes=0,nextRenew=8L*1024*1024;
            long downloadDeadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(5);
            try(var source=storage.get(job.source().key());var output=Files.newOutputStream(input,StandardOpenOption.CREATE_NEW)){
                byte[] buffer=new byte[65536];int size;while((size=source.read(buffer))!=-1){if(System.nanoTime()>downloadDeadline||Thread.currentThread().isInterrupted())throw new IOException("Evidence download exceeded its processing time budget");bytes+=size;if(bytes>job.source().bytes())throw new IOException("Stored evidence size changed");output.write(buffer,0,size);if(bytes>=nextRenew){catalogue.renew(job);nextRenew=bytes+8L*1024*1024;}}
            }
            if(bytes!=job.source().bytes()||!VideoStorage.sha256(input).equals(job.source().sha256()))throw new IOException("Stored evidence integrity mismatch");
            var probe=transcode.probe(input);catalogue.renew(job);
            if(!probe.image()&&!catalogue.has(job,VideoMediaPolicy.Kind.PLAYABLE)){var playable=transcode.playable(input,directory,probe);catalogue.renew(job);catalogue.derived(job,VideoMediaPolicy.Kind.PLAYABLE,playable,"video/mp4","mp4");}
            for(int width:new int[]{480,960,1920}){var kind=VideoMediaPolicy.Kind.valueOf("PREVIEW_"+width);if(catalogue.has(job,kind))continue;var preview=transcode.preview(input,directory,width);catalogue.renew(job);catalogue.derived(job,kind,preview,"image/webp","webp");}
            var metadata=json.createObjectNode().put("codec",probe.codec()).put("width",probe.width()).put("height",probe.height()).put("timingVerified",probe.timingVerified());if(probe.duration()!=null)metadata.put("durationSeconds",probe.duration());if(probe.frameRate()!=null)metadata.put("frameRate",probe.frameRate());catalogue.complete(job,metadata.toString());
        }catch(VideoEvidenceTranscoder.Review review){catalogue.failed(job,review.getMessage(),true);}
        catch(Exception unavailable){catalogue.failed(job,unavailable.getClass().getSimpleName(),false);}
        finally{if(directory!=null)try{files.cleanWork(directory);}catch(IOException failed){org.slf4j.LoggerFactory.getLogger(VideoProcessingWorker.class).warn("Evidence temporary cleanup deferred ({})",failed.getClass().getSimpleName());}}
        return true;
    }
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=45000,fixedDelay=15000)
    public void drain(){if(!properties.enabled()||!storage.configured()||!active.compareAndSet(false,true))return;executor.execute(()->{try{catalogue.reconcile(100);processOne();}catch(Exception unavailable){org.slf4j.LoggerFactory.getLogger(VideoProcessingWorker.class).warn("Evidence recovery deferred ({})",unavailable.getClass().getSimpleName());}finally{active.set(false);}});}
    @Override @jakarta.annotation.PreDestroy public void close(){executor.shutdownNow();}
}
