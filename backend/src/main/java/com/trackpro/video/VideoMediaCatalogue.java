package com.trackpro.video;

import com.trackpro.service.SqlInstant;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Short database transactions surround leased I/O; no database connection is held during a media transfer. */
@Service
public class VideoMediaCatalogue {
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final VideoEvidenceContext context;
    public record Row(UUID id,UUID organisation,UUID device,String key,String contentType,long bytes,String sha256,Instant captured,Instant received,Instant expires,boolean legalHold,String state,Instant deleted,UUID token){}
    public VideoMediaCatalogue(JdbcTemplate jdbc,PlatformTransactionManager manager){this(jdbc,manager,null);}
    @org.springframework.beans.factory.annotation.Autowired
    public VideoMediaCatalogue(JdbcTemplate jdbc,PlatformTransactionManager manager,VideoEvidenceContext context){this.jdbc=jdbc;this.context=context;tx=new TransactionTemplate(manager);tx.setTimeout(15);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    static Row row(Map<String,Object> row){return new Row((UUID)row.get("id"),(UUID)row.get("organisation_id"),(UUID)row.get("device_id"),(String)row.get("object_key"),(String)row.get("content_type"),((Number)row.get("size_bytes")).longValue(),(String)row.get("sha256"),at(row.get("captured_at")),at(row.get("received_at")),at(row.get("expires_at")),Boolean.TRUE.equals(row.get("legal_hold")),(String)row.get("upload_state"),at(row.get("deleted_at")),(UUID)row.get("lease_token"));}
    private static Instant at(Object value){return value==null?null:SqlInstant.read(value);}
    public Optional<Row> find(UUID id){return jdbc.queryForList("SELECT * FROM video_media WHERE id=?",id).stream().findFirst().map(VideoMediaCatalogue::row);}
    public boolean stage(VideoLocalFiles.Local file){return Boolean.TRUE.equals(tx.execute(status->{
        var devices=jdbc.queryForList("SELECT organisation_id,data_visible_from FROM devices WHERE id=? AND lower(device_type)='dashcam' FOR UPDATE",file.device());
        if(devices.isEmpty()||devices.get(0).get("organisation_id")==null)throw new IllegalStateException("Evidence requires an account-owned recorder");
        var device=devices.get(0);Instant boundary=at(device.get("data_visible_from"));
        if(boundary!=null&&file.receivedAt().isBefore(boundary))throw new IllegalStateException("Historical evidence ownership requires review");
        UUID organisation=(UUID)device.get("organisation_id");
        if(file.organisationHint()!=null&&(!organisation.equals(file.organisationHint())||!Objects.equals(boundary,file.ownershipBoundaryHint())))throw new IllegalStateException("Recorder request ownership changed before evidence receipt");
        var existing=find(file.id());if(existing.isPresent()){
            if(!file.device().equals(existing.get().device())||!organisation.equals(existing.get().organisation())||file.bytes()!=existing.get().bytes())throw new IllegalStateException("Evidence identity conflict");
            return false;
        }
        String key=VideoMediaPolicy.key(organisation,file.device(),file.id(),file.receivedAt(),file.kind(),file.extension());
        var source=context==null?new VideoEvidenceContext.Context(null,VideoMediaPolicy.Retention.ALARM,null):context.resolve(file,organisation);
        if(source.captured()!=null&&boundary!=null&&source.captured().isBefore(boundary))throw new IllegalStateException("Recorded evidence predates the current account assignment");
        Instant captured=source.captured()!=null&&!source.captured().isAfter(file.receivedAt().plusSeconds(300))?source.captured():null;
        jdbc.update("""
            INSERT INTO video_media(id,organisation_id,device_id,event_id,kind,object_key,content_type,size_bytes,captured_at,received_at,retention_class,expires_at,legal_hold,upload_state,upload_attempts,delete_attempts,next_upload_at,local_cleanup_pending,original_name,created_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,false,'PENDING',0,0,CURRENT_TIMESTAMP,true,?,CURRENT_TIMESTAMP)
            """,file.id(),organisation,file.device(),source.event(),file.kind().name(),key,file.contentType(),file.bytes(),captured==null?null:Timestamp.from(captured),Timestamp.from(file.receivedAt()),source.retention().name(),Timestamp.from(source.retention().expires(file.receivedAt())),file.originalName());
        return true;
    }));}
    public Row claimUpload(){return tx.execute(status->{
        var rows=jdbc.queryForList("""
            SELECT m.* FROM video_media m JOIN devices d ON d.id=m.device_id
            WHERE m.deleted_at IS NULL AND m.organisation_id=d.organisation_id
              AND (d.data_visible_from IS NULL OR COALESCE(m.captured_at,m.received_at)>=d.data_visible_from)
              AND ((m.upload_state IN ('PENDING','RETRY') AND m.next_upload_at<=CURRENT_TIMESTAMP) OR (m.upload_state='UPLOADING' AND m.lease_until<CURRENT_TIMESTAMP))
            ORDER BY m.next_upload_at,m.id LIMIT 1 FOR UPDATE OF m SKIP LOCKED
            """);if(rows.isEmpty())return null;
        UUID id=(UUID)rows.get(0).get("id"),token=UUID.randomUUID();
        jdbc.update("UPDATE video_media SET upload_state='UPLOADING',upload_attempts=upload_attempts+1,lease_token=?,lease_until=? WHERE id=?",token,Timestamp.from(Instant.now().plusSeconds(1800)),id);
        return row(jdbc.queryForMap("SELECT * FROM video_media WHERE id=?",id));
    });}
    public void checksum(Row row,String checksum){
        if(row.sha256()!=null&&!row.sha256().equals(checksum))throw new IllegalStateException("Local evidence hash changed");
        int updated=jdbc.update("UPDATE video_media SET sha256=? WHERE id=? AND lease_token=? AND upload_state='UPLOADING' AND (sha256 IS NULL OR sha256=?)",checksum,row.id(),row.token(),checksum);
        if(updated!=1)throw new IllegalStateException("Evidence upload lease changed");
    }
    public void renew(Row row){if(jdbc.update("UPDATE video_media SET lease_until=? WHERE id=? AND lease_token=? AND upload_state='UPLOADING'",Timestamp.from(Instant.now().plusSeconds(1800)),row.id(),row.token())!=1)throw new IllegalStateException("Evidence upload lease changed");}
    public boolean stored(Row row,String checksum){return jdbc.update("UPDATE video_media SET upload_state='STORED',sha256=?,last_upload_error=NULL,lease_token=NULL,lease_until=NULL WHERE id=? AND lease_token=? AND upload_state='UPLOADING'",checksum,row.id(),row.token())==1;}
    public void uploadFailed(Row row,Exception error){jdbc.update("UPDATE video_media SET upload_state='RETRY',last_upload_error=?,next_upload_at=?,lease_token=NULL,lease_until=NULL WHERE id=? AND lease_token=? AND upload_state='UPLOADING'",safeError(error),Timestamp.from(Instant.now().plusSeconds(300)),row.id(),row.token());}
    public List<Row> cleanupRows(){return jdbc.queryForList("SELECT * FROM video_media WHERE upload_state IN ('STORED','DELETED') AND local_cleanup_pending=true ORDER BY id LIMIT 50").stream().map(VideoMediaCatalogue::row).toList();}
    public void cleaned(UUID id){jdbc.update("UPDATE video_media SET local_cleanup_pending=false WHERE id=? AND upload_state IN ('STORED','DELETED')",id);}
    public Row claimDelete(){return tx.execute(status->{
        var rows=jdbc.queryForList("""
            SELECT * FROM video_media WHERE legal_hold=false AND deleted_at IS NULL AND expires_at<=CURRENT_TIMESTAMP
              AND (next_delete_at IS NULL OR next_delete_at<=CURRENT_TIMESTAMP)
              AND (upload_state='STORED' OR (upload_state='DELETING' AND lease_until<CURRENT_TIMESTAMP))
            ORDER BY coalesce(next_delete_at,expires_at),expires_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            """);if(rows.isEmpty())return null;
        UUID id=(UUID)rows.get(0).get("id"),token=UUID.randomUUID();
        jdbc.update("UPDATE video_media SET upload_state='DELETING',delete_attempts=delete_attempts+1,lease_token=?,lease_until=? WHERE id=? AND legal_hold=false",token,Timestamp.from(Instant.now().plusSeconds(300)),id);
        return row(jdbc.queryForMap("SELECT * FROM video_media WHERE id=?",id));
    });}
    public void deleted(Row row){jdbc.update("UPDATE video_media SET upload_state='DELETED',deleted_at=CURRENT_TIMESTAMP,last_delete_error=NULL,lease_token=NULL,lease_until=NULL WHERE id=? AND lease_token=? AND upload_state='DELETING' AND legal_hold=false",row.id(),row.token());}
    public void deleteFailed(Row row,Exception error){Integer attempts=jdbc.queryForObject("SELECT delete_attempts FROM video_media WHERE id=?",Integer.class,row.id());long delay=Math.min(3600,60L<<Math.min(6,Math.max(0,(attempts==null?1:attempts)-1)));jdbc.update("UPDATE video_media SET upload_state='STORED',last_delete_error=?,next_delete_at=?,lease_token=NULL,lease_until=NULL WHERE id=? AND lease_token=? AND upload_state='DELETING'",safeError(error),Timestamp.from(Instant.now().plusSeconds(delay)),row.id(),row.token());}
    public boolean hasDeleteBacklog(){return !jdbc.queryForList("SELECT id FROM video_media WHERE deleted_at IS NULL AND legal_hold=false AND expires_at<=CURRENT_TIMESTAMP AND upload_state IN ('STORED','DELETING') LIMIT 1").isEmpty();}
    static String safeError(Exception error){return error.getClass().getSimpleName();}
}
