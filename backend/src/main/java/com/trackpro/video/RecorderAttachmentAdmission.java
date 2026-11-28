package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.mettax.MettaFiles;
import com.trackpro.service.SqlInstant;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable request identity and immutable file manifests prevent filename replay from creating new evidence. */
@Service
public class RecorderAttachmentAdmission {
    public record Grant(UUID id,RecorderIdentityService.Identity identity){}
    public record File(UUID id,UUID request,String name,long size,int type,UUID lease,boolean received){}
    private final JdbcTemplate jdbc;private final RecorderIdentityService identities;private final ObjectMapper json;private final TransactionTemplate tx;private final MettaFiles files;private final VideoMediaCatalogue catalogue;
    public RecorderAttachmentAdmission(JdbcTemplate jdbc,RecorderIdentityService identities,ObjectMapper json,PlatformTransactionManager manager,MettaFiles files,VideoMediaCatalogue catalogue){this.jdbc=jdbc;this.identities=identities;this.json=json;this.files=files;this.catalogue=catalogue;tx=new TransactionTemplate(manager);tx.setTimeout(15);}
    private void validate(Grant grant){
        identities.validate(grant.identity());
        var row=jdbc.queryForMap("SELECT * FROM video_recorder_commands WHERE id=?",grant.id());
        Instant expires=row.get("admission_until")==null?SqlInstant.read(row.get("created_at")).plusSeconds(1800):SqlInstant.read(row.get("admission_until"));
        if(!grant.identity().device().equals(row.get("device_id"))||!grant.identity().organisation().equals(row.get("organisation_id"))||grant.identity().version()!=((Number)row.get("credential_version")).longValue()||!expires.isAfter(Instant.now())||Set.of("REJECTED","FAILED").contains(row.get("status")))throw new IllegalArgumentException("Attachment admission expired or revoked");
    }
    public Grant authorize(String terminal,Map<String,Object> report){
        var identity=identities.transport(terminal);String number=String.valueOf(report.get("alertNumber")),identifier=String.valueOf(report.get("identifierHex"));
        if(!number.matches("[0-9a-fA-F]{32}")||!identifier.matches("[0-9a-fA-F]{32}"))throw new IllegalArgumentException("Invalid attachment request identity");
        UUID id=UUID.fromString(number.substring(0,8)+"-"+number.substring(8,12)+"-"+number.substring(12,16)+"-"+number.substring(16,20)+"-"+number.substring(20));var grant=new Grant(id,identity);
        return tx.execute(status->{
            var rows=jdbc.queryForList("SELECT * FROM video_recorder_commands WHERE id=? AND message_id=37384 FOR UPDATE",id);if(rows.isEmpty())throw new IllegalArgumentException("Unrequested recorder attachment");
            validate(grant);final com.fasterxml.jackson.databind.JsonNode args;try{args=json.readTree((String)rows.get(0).get("arguments"));}catch(java.io.IOException invalid){throw new IllegalArgumentException("Invalid stored attachment admission");}if(!identifier.equalsIgnoreCase(args.path("identifierHex").asText())||!number.equals(args.path("alertNumber").asText()))throw new IllegalArgumentException("Attachment identifier mismatch");
            var manifest=new TreeMap<String,Long>();long total=0;
            int advertised=Integer.parseInt(identifier.substring(28,30),16);
            if(!(report.get("files") instanceof List<?> listed)||listed.isEmpty()||listed.size()>Math.min(32,advertised))throw new IllegalArgumentException("Invalid attachment manifest or advertised file count");
            for(Object item:listed){if(!(item instanceof Map<?,?> file)||!(file.get("size") instanceof Number size))throw new IllegalArgumentException("Invalid attachment file");String name=String.valueOf(file.get("name"));long bytes=size.longValue();if(name.isBlank()||name.getBytes(com.trackpro.mettax.MettaCodec.GBK).length>50||name.contains("/")||name.contains("\\")||name.indexOf('\0')>=0||bytes<1||bytes>100L*1024*1024||manifest.putIfAbsent(name,bytes)!=null)throw new IllegalArgumentException("Invalid attachment file allowance");total+=bytes;}
            if(total>256L*1024*1024)throw new IllegalArgumentException("Attachment request exceeds its byte allowance");String encoded=json.valueToTree(manifest).toString();
            var existing=jdbc.queryForList("SELECT manifest FROM video_attachment_admissions WHERE command_id=?",id);
            if(existing.isEmpty()){
                jdbc.update("INSERT INTO video_attachment_admissions(command_id,manifest) VALUES(?,?)",id,encoded);
                manifest.forEach((name,bytes)->jdbc.update("INSERT INTO video_attachment_files(command_id,name,media_id,size_bytes) VALUES(?,?,?,?)",id,name,UUID.randomUUID(),bytes));
            }else if(!encoded.equals(existing.get(0).get("manifest")))throw new IllegalArgumentException("Attachment manifest changed");
            return grant;
        });
    }
    public File begin(Grant grant,String name,long size,int type){return tx.execute(status->{
        validate(grant);if(type<0||type>4)throw new IllegalArgumentException("Invalid attachment type");
        var rows=jdbc.queryForList("SELECT * FROM video_attachment_files WHERE command_id=? AND name=? FOR UPDATE",grant.id(),name);if(rows.isEmpty())throw new IllegalArgumentException("Attachment was not listed");var row=rows.get(0);UUID id=(UUID)row.get("media_id");
        if(size!=((Number)row.get("size_bytes")).longValue()||row.get("file_type")!=null&&type!=((Number)row.get("file_type")).intValue())throw new IllegalArgumentException("Attachment description changed");
        boolean received=row.get("state").equals("RECEIVED")||catalogue.find(id).isPresent()||Files.isRegularFile(files.path(grant.identity().device(),id));
        if(received){jdbc.update("UPDATE video_attachment_files SET state='RECEIVED',file_type=?,lease_token=NULL,lease_until=NULL WHERE command_id=? AND name=?",type,grant.id(),name);return new File(id,grant.id(),name,size,type,null,true);}
        if(row.get("lease_until")!=null&&SqlInstant.read(row.get("lease_until")).isAfter(Instant.now()))throw new IllegalArgumentException("Attachment is already receiving");
        UUID lease=UUID.randomUUID();jdbc.update("UPDATE video_attachment_files SET state='RECEIVING',file_type=?,lease_token=?,lease_until=? WHERE command_id=? AND name=?",type,lease,Timestamp.from(Instant.now().plusSeconds(300)),grant.id(),name);return new File(id,grant.id(),name,size,type,lease,false);
    });}
    public void renew(Grant grant,File file){validate(grant);if(!file.received()&&jdbc.update("UPDATE video_attachment_files SET lease_until=? WHERE command_id=? AND name=? AND lease_token=? AND state='RECEIVING'",Timestamp.from(Instant.now().plusSeconds(300)),file.request(),file.name(),file.lease())!=1)throw new IllegalArgumentException("Attachment lease changed");}
    public void received(Grant grant,File file){validate(grant);jdbc.update("UPDATE video_attachment_files SET state='RECEIVED',lease_token=NULL,lease_until=NULL WHERE command_id=? AND name=? AND lease_token=?",file.request(),file.name(),file.lease());}
    public void release(File file){if(file!=null&&file.lease()!=null)jdbc.update("UPDATE video_attachment_files SET lease_token=NULL,lease_until=NULL WHERE command_id=? AND name=? AND lease_token=?",file.request(),file.name(),file.lease());}
}
