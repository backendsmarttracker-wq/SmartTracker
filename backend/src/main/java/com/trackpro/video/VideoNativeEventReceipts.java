package com.trackpro.video;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
/** A receipt commits with its alarm. Native report admission holds the device lock throughout. */
@Service
public class VideoNativeEventReceipts {
    private final JdbcTemplate jdbc;private final ObjectMapper json;private final RecorderIdentityService identities;
    public VideoNativeEventReceipts(JdbcTemplate jdbc,ObjectMapper json,RecorderIdentityService identities){this.jdbc=jdbc;this.json=json;this.identities=identities;}
    private JsonNode ordered(JsonNode value){if(value.isObject()){ObjectNode result=json.createObjectNode();var keys=new TreeSet<String>();value.fieldNames().forEachRemaining(keys::add);for(String key:keys)result.set(key,ordered(value.get(key)));return result;}if(value.isArray()){ArrayNode result=json.createArrayNode();value.forEach(item->result.add(ordered(item)));return result;}return value;}
    private String key(String kind,Map<String,Object> data){return VideoEvidenceWorkflows.fingerprint(kind+"\n"+ordered(json.valueToTree(data)));}
    public UUID existing(UUID device,String kind,Map<String,Object> data){var identity=identities.transport(device);var rows=jdbc.queryForList("SELECT event_id FROM video_native_event_receipts WHERE device_id=? AND organisation_id=? AND credential_version=? AND event_key=?",device,identity.organisation(),identity.version(),key(kind,data));return rows.isEmpty()?null:(UUID)rows.get(0).get("event_id");}
    public void remember(UUID device,String kind,Map<String,Object> data,UUID event){var identity=identities.transport(device);jdbc.update("INSERT INTO video_native_event_receipts(device_id,organisation_id,credential_version,event_key,event_id) VALUES(?,?,?,?,?)",device,identity.organisation(),identity.version(),key(kind,data),event);}
}
