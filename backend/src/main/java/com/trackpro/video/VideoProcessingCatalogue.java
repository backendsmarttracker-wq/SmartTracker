package com.trackpro.video;

import com.trackpro.service.SqlInstant;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class VideoProcessingCatalogue {
    public record Job(VideoMediaCatalogue.Row source,UUID lease,int attempt){}
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final VideoDerivedFiles files;
    public VideoProcessingCatalogue(JdbcTemplate jdbc,PlatformTransactionManager manager,VideoDerivedFiles files){this.jdbc=jdbc;this.files=files;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    Job claim(){return tx.execute(status->{
        jdbc.queryForList("SELECT id FROM video_processing_budget WHERE id=1 FOR UPDATE");
        if(jdbc.queryForObject("SELECT count(*) FROM video_media WHERE processing_state='PROCESSING' AND process_lease_until>CURRENT_TIMESTAMP",Integer.class)>0)return null;
        var rows=jdbc.queryForList("SELECT m.* FROM video_media m JOIN devices d ON d.id=m.device_id WHERE m.source_media_id IS NULL AND m.deleted_at IS NULL AND m.upload_state='STORED' AND m.sha256 IS NOT NULL AND m.organisation_id=d.organisation_id AND (d.data_visible_from IS NULL OR coalesce(m.captured_at,m.received_at)>=d.data_visible_from) AND (m.legal_hold=true OR m.expires_at>CURRENT_TIMESTAMP) AND ((m.processing_state IN ('PENDING','RETRY') AND m.next_process_at<=CURRENT_TIMESTAMP) OR (m.processing_state='PROCESSING' AND m.process_lease_until<CURRENT_TIMESTAMP)) ORDER BY m.next_process_at,m.id LIMIT 1 FOR UPDATE OF m SKIP LOCKED");
        if(rows.isEmpty())return null;var row=rows.get(0);UUID lease=UUID.randomUUID(),id=(UUID)row.get("id");jdbc.update("UPDATE video_media SET processing_state='PROCESSING',process_attempts=process_attempts+1,process_lease_token=?,process_lease_until=? WHERE id=?",lease,Timestamp.from(Instant.now().plusSeconds(1200)),id);
        return new Job(VideoMediaCatalogue.row(row),lease,((Number)row.get("process_attempts")).intValue()+1);
    });}
    void renew(Job job){if(jdbc.update("UPDATE video_media SET process_lease_until=? WHERE id=? AND process_lease_token=? AND processing_state='PROCESSING' AND process_lease_until>CURRENT_TIMESTAMP",Timestamp.from(Instant.now().plusSeconds(1200)),job.source().id(),job.lease())!=1)throw new IllegalStateException("Evidence processing lease changed");}
    boolean has(Job job,VideoMediaPolicy.Kind kind){return jdbc.queryForObject("SELECT count(*) FROM video_media WHERE source_media_id=? AND kind=?",Integer.class,job.source().id(),kind.name())>0;}
    UUID derived(Job job,VideoMediaPolicy.Kind kind,Path output,String type,String extension)throws IOException{
        if(!Set.of(VideoMediaPolicy.Kind.PLAYABLE,VideoMediaPolicy.Kind.PREVIEW_480,VideoMediaPolicy.Kind.PREVIEW_960,VideoMediaPolicy.Kind.PREVIEW_1920).contains(kind)||kind==VideoMediaPolicy.Kind.PLAYABLE&&(!type.equals("video/mp4")||!extension.equals("mp4"))||kind!=VideoMediaPolicy.Kind.PLAYABLE&&(!type.equals("image/webp")||!extension.equals("webp")))throw new IllegalArgumentException("Invalid derived evidence type");
        UUID id=UUID.nameUUIDFromBytes((job.source().id()+":"+kind.name()).getBytes(StandardCharsets.US_ASCII));
        try{return tx.execute(status->{
            var source=job.source();jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",source.device());
            var devices=jdbc.queryForList("SELECT organisation_id,data_visible_from FROM devices WHERE id=?",source.device());var parents=jdbc.queryForList("SELECT * FROM video_media WHERE id=? AND process_lease_token=? AND processing_state='PROCESSING' AND process_lease_until>CURRENT_TIMESTAMP FOR UPDATE",source.id(),job.lease());if(devices.size()!=1||parents.size()!=1)throw new IllegalStateException("Evidence processing permission changed");
            var device=devices.get(0);var parent=parents.get(0);var current=VideoMediaCatalogue.row(parent);Instant boundary=device.get("data_visible_from")==null?null:SqlInstant.read(device.get("data_visible_from"));
            if(!Objects.equals(device.get("organisation_id"),source.organisation())||current.deleted()!=null||!current.state().equals("STORED")||!current.legalHold()&&!current.expires().isAfter(Instant.now())||boundary!=null&&(current.captured()==null?current.received():current.captured()).isBefore(boundary))throw new IllegalStateException("Evidence processing permission changed");
            var previous=jdbc.queryForList("SELECT id FROM video_media WHERE source_media_id=? AND kind=?",source.id(),kind.name());if(!previous.isEmpty())return (UUID)previous.get(0).get("id");
            VideoDerivedFiles.Receipt receipt;try{receipt=files.adopt(source.device(),id,output,kind.name().toLowerCase(Locale.ROOT)+"."+extension,source.organisation(),boundary,source.received(),source.id(),kind);}catch(IOException failed){throw new java.io.UncheckedIOException(failed);}
            String key=VideoMediaPolicy.key(source.organisation(),source.device(),source.id(),source.received(),kind,extension);
            jdbc.update("INSERT INTO video_media(id,organisation_id,device_id,event_id,source_media_id,kind,object_key,content_type,size_bytes,sha256,captured_at,received_at,retention_class,expires_at,legal_hold,processing_state,original_name) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'READY',?)",id,source.organisation(),source.device(),parent.get("event_id"),source.id(),kind.name(),key,type,receipt.bytes(),receipt.sha256(),source.captured()==null?null:Timestamp.from(source.captured()),Timestamp.from(source.received()),parent.get("retention_class"),Timestamp.from(source.expires()),current.legalHold(),kind.name().toLowerCase(Locale.ROOT)+"."+extension);return id;
        });}catch(java.io.UncheckedIOException failed){throw failed.getCause();}
    }
    void complete(Job job,String metadata){jdbc.update("UPDATE video_media SET processing_state='READY',process_error=NULL,media_metadata=?,process_lease_token=NULL,process_lease_until=NULL WHERE id=? AND process_lease_token=?",metadata,job.source().id(),job.lease());}
    void failed(Job job,String reason,boolean permanent){jdbc.update("UPDATE video_media SET processing_state=?,process_error=?,next_process_at=?,process_lease_token=NULL,process_lease_until=NULL WHERE id=? AND process_lease_token=?",permanent||job.attempt()>=3?"REVIEW":"RETRY",reason,Timestamp.from(Instant.now().plusSeconds(300)),job.source().id(),job.lease());}
    public record Reconciliation(int recovered,int retired,int temporaryDirectories){}
    public Reconciliation reconcile(int limit)throws IOException{
        var active=new HashSet<UUID>();for(var row:jdbc.queryForList("SELECT process_lease_token FROM video_media WHERE processing_state='PROCESSING' AND process_lease_until>CURRENT_TIMESTAMP"))if(row.get("process_lease_token") instanceof UUID lease)active.add(lease);
        int temporary=files.cleanStaleWork(active,Instant.now().minusSeconds(3600),32),recovered=0,retired=0;
        for(var manifest:files.recoveryCandidates(limit)){
            try{int outcome=restore(manifest);if(outcome==1)recovered++;if(outcome==2)retired++;}
            catch(java.io.UncheckedIOException invalid){problem(manifest.id(),manifest.device(),manifest.source(),"Derived recovery integrity mismatch");}
        }
        for(var issue:files.problems())problem(issue.id(),issue.device(),null,issue.reason());return new Reconciliation(recovered,retired,temporary);
    }
    private void problem(UUID id,UUID device,UUID source,String reason){tx.executeWithoutResult(status->{jdbc.queryForList("SELECT id FROM video_processing_budget WHERE id=1 FOR UPDATE");issue(id,device,source,reason);});}
    private void issue(UUID id,UUID device,UUID source,String reason){if(jdbc.update("UPDATE video_recovery_issues SET reason=?,last_noticed_at=CURRENT_TIMESTAMP,resolved_at=NULL WHERE media_id=?",reason,id)==0)jdbc.update("INSERT INTO video_recovery_issues(media_id,device_id,source_media_id,reason) VALUES(?,?,?,?)",id,device,source,reason);}
    private int restore(VideoDerivedFiles.Manifest manifest){return tx.execute(status->{
        jdbc.queryForList("SELECT id FROM video_processing_budget WHERE id=1 FOR UPDATE");
        if(jdbc.queryForObject("SELECT count(*) FROM video_media WHERE processing_state='PROCESSING' AND process_lease_until>CURRENT_TIMESTAMP",Integer.class)>0)return 0;
        var existing=jdbc.queryForList("SELECT source_media_id,device_id,organisation_id,kind,size_bytes,sha256 FROM video_media WHERE id=?",manifest.id());
        if(!existing.isEmpty()){var row=existing.get(0);if(!Objects.equals(row.get("source_media_id"),manifest.source())||!Objects.equals(row.get("device_id"),manifest.device())||!Objects.equals(row.get("organisation_id"),manifest.organisation())||!Objects.equals(row.get("kind"),manifest.kind())||((Number)row.get("size_bytes")).longValue()!=manifest.bytes()||!Objects.equals(row.get("sha256"),manifest.sha256()))issue(manifest.id(),manifest.device(),manifest.source(),"Derived catalogue identity conflict");else jdbc.update("UPDATE video_recovery_issues SET resolved_at=CURRENT_TIMESTAMP WHERE media_id=? AND resolved_at IS NULL",manifest.id());return 0;}
        var devices=jdbc.queryForList("SELECT organisation_id,data_visible_from FROM devices WHERE id=? FOR UPDATE",manifest.device());var originals=jdbc.queryForList("SELECT * FROM video_media WHERE id=? FOR UPDATE",manifest.source());
        if(originals.size()!=1){issue(manifest.id(),manifest.device(),manifest.source(),"Original evidence receipt is missing");return 0;}
        var original=originals.get(0);var source=VideoMediaCatalogue.row(original);
        if(original.get("source_media_id")!=null||!source.device().equals(manifest.device())||!source.organisation().equals(manifest.organisation())||source.received().toEpochMilli()!=manifest.receivedAt()){issue(manifest.id(),manifest.device(),manifest.source(),"Derived source ownership identity conflict");return 0;}
        boolean retired=!source.legalHold()&&(source.deleted()!=null||!source.expires().isAfter(Instant.now()));
        Instant boundary=devices.isEmpty()||devices.get(0).get("data_visible_from")==null?null:SqlInstant.read(devices.get(0).get("data_visible_from"));
        if(!retired&&(devices.size()!=1||!source.organisation().equals(devices.get(0).get("organisation_id"))||!Objects.equals(manifest.boundary(),boundary==null?null:boundary.toString())||boundary!=null&&(source.captured()==null?source.received():source.captured()).isBefore(boundary))){issue(manifest.id(),manifest.device(),manifest.source(),"Derived evidence ownership changed");return 0;}
        if(!retired&&(!source.state().equals("STORED")||source.deleted()!=null||source.sha256()==null)){issue(manifest.id(),manifest.device(),manifest.source(),"Original evidence is not verified in storage");return 0;}
        VideoDerivedFiles.Receipt local;try{local=files.restore(manifest);}catch(IOException invalid){throw new java.io.UncheckedIOException(invalid);}
        var kind=VideoMediaPolicy.Kind.valueOf(manifest.kind());String extension=kind==VideoMediaPolicy.Kind.PLAYABLE?"mp4":"webp",type=kind==VideoMediaPolicy.Kind.PLAYABLE?"video/mp4":"image/webp";String key=VideoMediaPolicy.key(source.organisation(),source.device(),source.id(),source.received(),kind,extension);
        jdbc.update("INSERT INTO video_media(id,organisation_id,device_id,event_id,source_media_id,kind,object_key,content_type,size_bytes,sha256,captured_at,received_at,retention_class,expires_at,legal_hold,processing_state,original_name,upload_state,deleted_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'READY',?,?,?)",manifest.id(),source.organisation(),source.device(),original.get("event_id"),source.id(),kind.name(),key,type,local.bytes(),local.sha256(),source.captured()==null?null:Timestamp.from(source.captured()),Timestamp.from(source.received()),original.get("retention_class"),Timestamp.from(source.expires()),source.legalHold(),manifest.name(),retired?"DELETED":"PENDING",retired?Timestamp.from(Instant.now()):null);
        jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_DERIVED_RECOVERED',NULL,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),manifest.id(),"{\"source\":\""+source.id()+"\",\"expired\":"+retired+"}");jdbc.update("UPDATE video_recovery_issues SET resolved_at=CURRENT_TIMESTAMP WHERE media_id=? AND resolved_at IS NULL",manifest.id());return retired?2:1;
    });}
}
