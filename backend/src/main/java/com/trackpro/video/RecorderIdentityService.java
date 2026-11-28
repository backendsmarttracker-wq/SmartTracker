package com.trackpro.video;

import com.trackpro.exception.*;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.mettax.MettaConnections;
import com.trackpro.security.*;
import com.trackpro.service.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Registration is limited to an explicit commissioning window; knowing an IMEI is not authentication. */
@Service
public class RecorderIdentityService {
    public record Identity(UUID device,UUID organisation,String terminal,long version,Instant boundary){}
    public record Enrolment(UUID deviceId,String terminalId,Instant expiresAt,String host,int port){}
    private final JdbcTemplate jdbc;private final DeviceDirectoryService directory;private final DeviceLicenceGate licences;
    private final DeviceCommandPasswordCipher cipher;private final RecorderProperties properties;private final MettaConnections connections;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.mettax.MettaFiles uploadFiles;
    public RecorderIdentityService(JdbcTemplate jdbc,DeviceDirectoryService directory,DeviceLicenceGate licences,DeviceCommandPasswordCipher cipher,RecorderProperties properties,MettaConnections connections){this.jdbc=jdbc;this.directory=directory;this.licences=licences;this.cipher=cipher;this.properties=properties;this.connections=connections;}
    @Transactional public Enrolment enrol(UUID id){
        if(!properties.enabled())throw new BadRequestException("Native recorder service is disabled");
        var device=directory.require(id,PlatformCapability.DEVICE_MANAGE);
        if(!"dashcam".equalsIgnoreCase(device.getDeviceType())||device.getOrganisation()==null)throw new BadRequestException("Select an account-owned recorder");
        licences.require(id,"video");
        String terminal=DashcamIdentity.providerUniqueId(device).replaceFirst("^0+(?!$)","");
        byte[] bytes=new byte[16];new SecureRandom().nextBytes(bytes);String encrypted=cipher.encrypt(HexFormat.of().formatHex(bytes));Instant until=Instant.now().plusSeconds(900);
        int updated=jdbc.update("UPDATE video_recorders SET organisation_id=?,terminal_id=?,auth_code_encrypted=?,credential_version=credential_version+1,ownership_boundary=?,enrolment_until=? WHERE device_id=?",device.getOrganisation().getId(),terminal,encrypted,timestamp(device.getDataVisibleFrom()),Timestamp.from(until),id);
        if(updated==0)jdbc.update("INSERT INTO video_recorders(device_id,organisation_id,terminal_id,auth_code_encrypted,ownership_boundary,enrolment_until) VALUES(?,?,?,?,?,?)",id,device.getOrganisation().getId(),terminal,encrypted,timestamp(device.getDataVisibleFrom()),Timestamp.from(until));
        jdbc.update("INSERT INTO security_audit_events(id,event_type,actor_id,subject_id,occurred_at,details) VALUES(?,'VIDEO_RECORDER_ENROLMENT',?,?,CURRENT_TIMESTAMP,'{}')",UUID.randomUUID(),CurrentUser.userId(),id);
        var old=connections.current(id);if(old!=null)old.channel().close();
        if(uploadFiles!=null)uploadFiles.revoke(id);
        return new Enrolment(id,terminal,until,properties.publicHost(),properties.controlPort());
    }
    private static Timestamp timestamp(Instant instant){return instant==null?null:Timestamp.from(instant);}
    private static Instant at(Object value){return value==null?null:SqlInstant.read(value);}
    private Map<String,Object> row(String terminal){
        var rows=jdbc.queryForList("SELECT r.*,d.organisation_id AS current_org,d.data_visible_from,d.archived_at FROM video_recorders r JOIN devices d ON d.id=r.device_id WHERE r.terminal_id=?",terminal.replaceFirst("^0+(?!$)",""));
        if(rows.size()!=1)throw new IllegalArgumentException("Recorder is not enrolled");var row=rows.get(0);
        if(row.get("archived_at")!=null||!Objects.equals(row.get("organisation_id"),row.get("current_org"))||!Objects.equals(at(row.get("ownership_boundary")),at(row.get("data_visible_from"))))throw new IllegalArgumentException("Recorder ownership requires new enrolment");
        licences.require((UUID)row.get("device_id"),"video");return row;
    }
    private static Identity identity(Map<String,Object> row){return new Identity((UUID)row.get("device_id"),(UUID)row.get("organisation_id"),(String)row.get("terminal_id"),((Number)row.get("credential_version")).longValue(),at(row.get("ownership_boundary")));}
    public String registrationCode(String terminal){var row=row(terminal);if(!at(row.get("enrolment_until")).isAfter(Instant.now()))throw new IllegalArgumentException("Recorder commissioning window expired");return cipher.decrypt((String)row.get("auth_code_encrypted"));}
    public Identity authenticate(String terminal,byte[] body,int protocolVersion){
        var row=row(terminal);byte[] supplied=body;
        if(protocolVersion>=0){if(body.length<1)throw new IllegalArgumentException("Missing recorder authentication");int size=body[0]&255;if(size<1||body.length!=1+size+15+20)throw new IllegalArgumentException("Invalid recorder authentication layout");supplied=Arrays.copyOfRange(body,1,1+size);}
        byte[] expected=cipher.decrypt((String)row.get("auth_code_encrypted")).getBytes(StandardCharsets.US_ASCII);
        if(!MessageDigest.isEqual(expected,supplied))throw new IllegalArgumentException("Recorder authentication refused");return identity(row);
    }
    public void validate(Identity session){var row=row(session.terminal());if(!session.equals(identity(row)))throw new IllegalArgumentException("Recorder credentials or ownership changed");}
    public Identity transport(String terminal){return identity(row(terminal));}
    public Identity transport(UUID device){var rows=jdbc.queryForList("SELECT terminal_id FROM video_recorders WHERE device_id=?",device);if(rows.isEmpty())throw new IllegalArgumentException("Recorder is not enrolled");return transport((String)rows.get(0).get("terminal_id"));}
    public String uploadPassword(Identity identity,UUID request){
        validate(identity);
        try{var mac=javax.crypto.Mac.getInstance("HmacSHA256");mac.init(new javax.crypto.spec.SecretKeySpec(cipher.decrypt((String)row(identity.terminal()).get("auth_code_encrypted")).getBytes(StandardCharsets.US_ASCII),"HmacSHA256"));return HexFormat.of().formatHex(mac.doFinal(("recording-upload:"+request).getBytes(StandardCharsets.US_ASCII))).substring(0,48);}
        catch(GeneralSecurityException impossible){throw new IllegalStateException("Unable to prepare recording admission");}
    }
    public Identity require(UUID id,PlatformCapability capability){directory.require(id,capability);var rows=jdbc.queryForList("SELECT terminal_id FROM video_recorders WHERE device_id=?",id);if(rows.isEmpty())throw new NotFoundException("Recorder is not enrolled");return identity(row((String)rows.get(0).get("terminal_id")));}
    public void touch(Identity identity){validate(identity);jdbc.update("UPDATE video_recorders SET last_seen_at=CURRENT_TIMESTAMP WHERE device_id=? AND credential_version=?",identity.device(),identity.version());jdbc.update("UPDATE devices SET last_communication_at=CURRENT_TIMESTAMP WHERE id=?",identity.device());}
}
