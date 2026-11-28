package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.exception.*;
import com.trackpro.security.*;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.licensing.DeviceLicenceGate;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VideoMediaService {
    private final VideoMediaCatalogue catalogue;private final VideoStorage storage;private final DeviceDirectoryService directory;
    private final DeviceLicenceGate licences;private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final ObjectMapper json;
    public record Link(String url,Instant expiresAt,String contentType,long size,String sha256){}
    public record Summary(UUID id,UUID deviceId,String kind,String contentType,long size,String sha256,Instant capturedAt,Instant receivedAt,String retentionClass,Instant expiresAt,boolean legalHold,String state,Instant deletedAt){}
    public VideoMediaService(VideoMediaCatalogue catalogue,VideoStorage storage,DeviceDirectoryService directory,DeviceLicenceGate licences,JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json){this.catalogue=catalogue;this.storage=storage;this.directory=directory;this.licences=licences;this.jdbc=jdbc;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    private VideoMediaCatalogue.Row require(UUID id,PlatformCapability capability){
        var row=catalogue.find(id).orElseThrow(()->new NotFoundException("Video evidence not found"));
        var device=directory.require(row.device(),capability);
        if(!"dashcam".equalsIgnoreCase(device.getDeviceType())||device.getOrganisation()==null||!device.getOrganisation().getId().equals(row.organisation()))throw new NotFoundException("Video evidence not found");
        Instant captured=row.captured()==null?row.received():row.captured();
        if(device.getDataVisibleFrom()!=null&&captured.isBefore(device.getDataVisibleFrom()))throw new NotFoundException("Video evidence not found");
        licences.require(device.getId(),"video");return row;
    }
    public Link link(UUID id){
        var row=require(id,PlatformCapability.DEVICE_READ);
        if(row.deleted()!=null||!row.legalHold()&&!row.expires().isAfter(Instant.now())||row.state().equals("DELETING"))throw new ResponseStatusException(HttpStatus.GONE,"Video evidence has expired or been removed");
        if(!row.state().equals("STORED"))throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Video evidence is awaiting verified cloud storage");
        Instant now=Instant.now();var lifetime=row.legalHold()||row.expires().isAfter(now.plus(VideoStorage.LINK_LIFETIME))?VideoStorage.LINK_LIFETIME:java.time.Duration.between(now,row.expires());
        try{return new Link(storage.presignedGet(row.key(),lifetime),now.plus(lifetime),row.contentType(),row.bytes(),row.sha256());}
        catch(RuntimeException unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Video playback signing is unavailable");}
    }
    public Summary hold(UUID id,boolean enabled,String reason){
        if(CurrentUser.principal().roles().stream().noneMatch(Set.of("SUPER_ADMIN","ADMIN","TENANT_ADMIN","PLATFORM_ADMIN")::contains))throw new org.springframework.security.access.AccessDeniedException("Administrator access required");
        if(reason==null||reason.isBlank()||reason.length()>500)throw new BadRequestException("Provide a legal-hold reason (maximum 500 characters)");
        return tx.execute(status->{
            var row=require(id,PlatformCapability.DEVICE_MANAGE);
            jdbc.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",row.device());
            jdbc.queryForList("SELECT id FROM video_media WHERE id=? FOR UPDATE",id);row=require(id,PlatformCapability.DEVICE_MANAGE);
            if(row.deleted()!=null||!row.state().equals("STORED"))throw new ResponseStatusException(HttpStatus.CONFLICT,"A legal hold requires stored evidence; deletion or upload may already be in progress");
            jdbc.update("UPDATE video_media SET legal_hold=? WHERE id=?",enabled,id);
            jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_LEGAL_HOLD',?,?,CURRENT_TIMESTAMP,?)",UUID.randomUUID(),CurrentUser.userId(),id,json.createObjectNode().put("enabled",enabled).put("previous",row.legalHold()).put("reason",reason.trim()).toString());
            return summary(id);
        });
    }
    public Summary summary(UUID id){var row=require(id,PlatformCapability.DEVICE_READ);var metadata=jdbc.queryForMap("SELECT kind,retention_class FROM video_media WHERE id=?",id);return new Summary(id,row.device(),(String)metadata.get("kind"),row.contentType(),row.bytes(),row.sha256(),row.captured(),row.received(),(String)metadata.get("retention_class"),row.expires(),row.legalHold(),row.state(),row.deleted());}
    public byte[] telemetry(UUID device,UUID id,long offset,int limit){
        var row=require(id,PlatformCapability.DEVICE_READ);if(!row.device().equals(device))throw new NotFoundException("Video evidence not found");
        if(!row.state().equals("STORED")||row.deleted()!=null||!row.legalHold()&&!row.expires().isAfter(Instant.now()))throw new ResponseStatusException(HttpStatus.GONE,"Video evidence is unavailable");
        if(offset<0||limit<1||limit>100||row.bytes()%64!=0)throw new BadRequestException("Invalid attached telemetry range");
        long start=offset*64;if(start>=row.bytes())return new byte[0];int bytes=(int)Math.min((long)limit*64,row.bytes()-start);
        try(var stream=storage.getRange(row.key(),start,bytes)){byte[] result=stream.readNBytes(bytes+1);if(result.length!=bytes)throw new java.io.IOException("Stored telemetry range mismatch");return result;}
        catch(Exception unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Attached telemetry is temporarily unavailable");}
    }
}
