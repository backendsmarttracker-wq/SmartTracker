package com.trackpro.video;

import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.mettax.MettaFiles;
import com.trackpro.security.DeviceCommandPasswordCipher;
import java.io.*;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable vendor originals enter the same integrity/upload/retention pipeline as recorder attachments. */
@Service
public class VideoVendorMediaWorker implements AutoCloseable {
    private final JdbcTemplate jdbc;private final VideoVendorService vendors;private final VideoVendorHttp http;private final DeviceCommandPasswordCipher cipher;private final DeviceLicenceGate licences;private final MettaFiles files;private final VideoLocalFiles local;private final VideoMediaCatalogue catalogue;private final VideoStorage storage;private final Path root;private final TransactionTemplate tx;
    @Value("${VIDEO_VENDOR_MEDIA_ENABLED:false}") private boolean enabled;
    private final AtomicBoolean running=new AtomicBoolean();private final ExecutorService worker=Executors.newSingleThreadExecutor(task->{var thread=new Thread(task,"video-vendor-evidence");thread.setDaemon(true);return thread;});
    public VideoVendorMediaWorker(JdbcTemplate jdbc,VideoVendorService vendors,VideoVendorHttp http,DeviceCommandPasswordCipher cipher,DeviceLicenceGate licences,MettaFiles files,VideoLocalFiles local,VideoMediaCatalogue catalogue,VideoStorage storage,PlatformTransactionManager manager,@Value("${trackpro.mettax.upload-directory:./uploads/mettax}") String root){this.jdbc=jdbc;this.vendors=vendors;this.http=http;this.cipher=cipher;this.licences=licences;this.files=files;this.local=local;this.catalogue=catalogue;this.storage=storage;this.root=Path.of(root).toAbsolutePath().normalize();tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    private Map<String,Object> claim(){return tx.execute(status->{var rows=jdbc.queryForList("SELECT * FROM video_vendor_media WHERE state IN ('PENDING','RETRY','RECEIVING') AND next_attempt_at<=CURRENT_TIMESTAMP AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP) ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED");if(rows.isEmpty())return null;var row=rows.get(0);UUID token=UUID.randomUUID();jdbc.update("UPDATE video_vendor_media SET lease_token=?,lease_until=?,attempts=attempts+1 WHERE id=?",token,Timestamp.from(Instant.now().plusSeconds(180)),row.get("id"));row.put("lease_token",token);return row;});}
    private boolean permitted(Map<String,Object> row){var devices=jdbc.queryForList("SELECT organisation_id,data_visible_from,archived_at FROM devices WHERE id=?",row.get("device_id"));if(devices.size()!=1)return false;var device=devices.get(0);return device.get("archived_at")==null&&Objects.equals(device.get("organisation_id"),row.get("organisation_id"))&&Objects.equals(VideoVendorService.at(device.get("data_visible_from")),VideoVendorService.at(row.get("ownership_boundary")))&&licences.permits((UUID)row.get("device_id"),"video");}
    private void finish(Map<String,Object> row,String state,String error,int wait){jdbc.update("UPDATE video_vendor_media SET state=?,last_error=?,next_attempt_at=?,lease_token=NULL,lease_until=NULL WHERE id=? AND lease_token=?",state,error,Timestamp.from(Instant.now().plusSeconds(wait)),row.get("id"),row.get("lease_token"));}
    public boolean runOne(){if(!storage.configured())return false;var row=claim();if(row==null)return false;Path temporary=null;MettaFiles.Upload upload=null;try{
        if(!permitted(row)){finish(row,"CANCELLED","Recorder account, licence or assignment changed",0);return true;}UUID device=(UUID)row.get("device_id"),media=(UUID)row.get("media_id");var existing=catalogue.find(media);if(existing.isPresent()&&"STORED".equals(existing.get().state())){finish(row,"STORED",null,0);return true;}
        if(Files.isRegularFile(local.path(device,media),LinkOption.NOFOLLOW_LINKS)){catalogue.stage(local.read(device,media));finish(row,"RECEIVING",null,30);return true;}
        if(existing.isPresent()&&"UPLOADING".equals(existing.get().state())){finish(row,"RECEIVING",null,30);return true;}
        if(VideoVendorService.at(row.get("deadline_at")).isBefore(Instant.now())){finish(row,"NO_MEDIA","No verified vendor media received within two hours",0);return true;}
        var connection=vendors.connection((UUID)row.get("connection_id"));if(!Boolean.TRUE.equals(connection.get("enabled"))){finish(row,"CANCELLED","Vendor connection is disabled",0);return true;}
        Path spool=root.resolve("recorder-spool"),directory=spool.resolve("vendor-downloads");if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool)||Files.isSymbolicLink(directory))throw new IOException("Invalid vendor spool directory");Files.createDirectories(directory);temporary=directory.resolve(row.get("id")+"-"+row.get("lease_token")+".part");
        http.media(cipher.decrypt((String)row.get("source_url_encrypted")),vendors.hosts(connection),temporary,()->{if(!permitted(row)||jdbc.update("UPDATE video_vendor_media SET lease_until=? WHERE id=? AND lease_token=?",Timestamp.from(Instant.now().plusSeconds(180)),row.get("id"),row.get("lease_token"))!=1)throw new IllegalStateException("Vendor media admission changed");});
        String checksum=VideoStorage.sha256(temporary);if(row.get("expected_sha256")!=null&&!checksum.equals(row.get("expected_sha256")))throw new IOException("Vendor media hash mismatch");if(!permitted(row))throw new org.springframework.security.access.AccessDeniedException("Vendor media ownership changed");String name="vendor-"+("PHOTO".equals(row.get("media_kind"))?"photo.bin":"clip.bin");int type="PHOTO".equals(row.get("media_kind"))?0:2;long size=Files.size(temporary);upload=files.beginBound(device,name,type,size,media,(UUID)row.get("organisation_id"),VideoVendorService.at(row.get("ownership_boundary")));
        try(var input=Files.newInputStream(temporary)){byte[] buffer=new byte[65536];int count;long offset=0;while((count=input.read(buffer))!=-1){files.chunk(upload,name,offset,Arrays.copyOf(buffer,count));offset+=count;}}files.completion(upload,name,type,size);upload=null;catalogue.stage(local.read(device,media));finish(row,"RECEIVING",null,15);
    }catch(org.springframework.security.access.AccessDeniedException denied){finish(row,"CANCELLED","Vendor media permission changed",0);}
    catch(Exception unavailable){boolean expired=VideoVendorService.at(row.get("deadline_at")).isBefore(Instant.now());finish(row,expired?"NO_MEDIA":"RETRY",unavailable.getClass().getSimpleName(),300);}
    finally{if(upload!=null)files.abandon(upload);if(temporary!=null)try{Files.deleteIfExists(temporary);}catch(IOException deferred){}}
        return true;
    }
    int sweepTemporary()throws IOException{
        Path spool=root.resolve("recorder-spool"),directory=spool.resolve("vendor-downloads");
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(spool)||Files.isSymbolicLink(directory)||!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))return 0;
        int removed=0,examined=0;Instant before=Instant.now().minusSeconds(600);
        try(var entries=Files.newDirectoryStream(directory,"*.part")){for(Path file:entries){if(++examined>1000)break;String name=file.getFileName().toString();if(!name.matches("[a-f0-9-]{36}-[a-f0-9-]{36}\\.part")||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||!Files.getLastModifiedTime(file,LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(before))continue;
            UUID intent,lease;try{intent=UUID.fromString(name.substring(0,36));lease=UUID.fromString(name.substring(37,73));}catch(IllegalArgumentException malformed){continue;}
            int active=jdbc.queryForObject("SELECT count(*) FROM video_vendor_media WHERE id=? AND lease_token=? AND lease_until>CURRENT_TIMESTAMP",Integer.class,intent,lease);
            if(active==0&&!Files.isSymbolicLink(file)&&!Files.isSymbolicLink(directory)){Files.delete(file);removed++;}
        }}return removed;
    }
    @org.springframework.scheduling.annotation.Scheduled(initialDelay=90000,fixedDelay=15000) public void drain(){if(!enabled||!running.compareAndSet(false,true))return;worker.execute(()->{try{try{sweepTemporary();}catch(IOException deferred){}for(int n=0;n<2;n++)if(!runOne())break;}finally{running.set(false);}});}
    @Override @jakarta.annotation.PreDestroy public void close(){worker.shutdownNow();}
}
