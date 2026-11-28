package com.trackpro.video;
import com.trackpro.alert.service.AlertService;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.security.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class VideoVendorTestFixture implements AutoCloseable {
    final RecordingResourceStoreTest db=new RecordingResourceStoreTest();final DeviceLicenceGate licences=mock(DeviceLicenceGate.class);final AlertService alerts=mock(AlertService.class);final DeviceCommandPasswordCipher cipher=new DeviceCommandPasswordCipher(Base64.getEncoder().encodeToString(new byte[32]));VideoVendorService vendors;DataSourceTransactionManager transactions;UUID connection;
    final String secret="test-only-vendor-signing-secret-at-least-32-characters";
    void setup(String vendor)throws Exception{
        db.setup();db.jdbc.execute("ALTER TABLE organisations ADD COLUMN status VARCHAR(30) DEFAULT 'Active'");db.jdbc.execute("ALTER TABLE devices ADD COLUMN archived_at TIMESTAMP WITH TIME ZONE");db.jdbc.execute("ALTER TABLE devices ADD COLUMN imei VARCHAR(30) DEFAULT '999000123456'");db.jdbc.execute("ALTER TABLE devices ADD COLUMN gateway_device_id UUID");
        for(String column:List.of("received_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP","latitude DOUBLE","longitude DOUBLE","speed_kph DOUBLE","metadata TEXT"))db.jdbc.execute("ALTER TABLE dashcam_events ADD COLUMN "+column);
        for(String migration:List.of("V93__video_event_operations.sql","V96__video_vendor_integrations.sql"))try(var input=new org.springframework.core.io.ClassPathResource("db/migration/"+migration).getInputStream()){for(String sql:new String(input.readAllBytes(),StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX")&&!sql.stripLeading().startsWith("INSERT INTO alert_rules"))db.jdbc.execute(sql);}
        var directory=mock(com.trackpro.service.DeviceDirectoryService.class);var device=mock(com.trackpro.model.DeviceEntity.class,RETURNS_DEEP_STUBS);when(device.getId()).thenReturn(db.device);when(device.getDeviceType()).thenReturn("Dashcam");when(device.getOrganisation().getId()).thenReturn(db.organisation);when(directory.require(eq(db.device),any())).thenReturn(device);when(licences.permits(db.device,"video")).thenReturn(true);transactions=new DataSourceTransactionManager(db.source);vendors=new VideoVendorService(db.jdbc,mock(DeviceScope.class),directory,licences,cipher,db.json,transactions,alerts);
        connection=vendors.save(null,new VideoVendorService.Config(db.organisation,vendor,"Test CMS connection",vendor.equals("SAMSARA")?"https://api.samsara.com":"https://api.vendor.example",null,List.of("cdn.vendor.example"),secret,db.json.createObjectNode().put("bearerToken","test-only-api-key"),true,Set.of("SAMSARA","BLACKVUE","STREAMAX","HIKVISION","GENERIC").contains(vendor))).id();vendors.bind(connection,new VideoVendorService.Binding("vendor-device-1",db.device));
    }
    byte[] payload(String id){return db.json.createObjectNode().put("id",id).put("imei","vendor-device-1").put("event_type","FCW").put("captured_at",Instant.now().minusSeconds(30).toString()).put("file_url","https://cdn.vendor.example/clip.mp4?token=private-test-value").put("lat",6.4).put("lon",3.3).put("speed",60).toString().getBytes(StandardCharsets.UTF_8);}
    String sign(String timestamp,byte[] body)throws Exception{var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));mac.update((timestamp+".").getBytes(StandardCharsets.US_ASCII));return HexFormat.of().formatHex(mac.doFinal(body));}
    VideoVendorService.Ingested ingest(byte[] body)throws Exception{String timestamp=Long.toString(Instant.now().getEpochSecond());return vendors.webhook(connection,timestamp,sign(timestamp,body),body);}
    @Override public void close(){db.close();}
}
