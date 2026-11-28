package com.trackpro.video;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class VideoNativeEventReceiptsTest {
    RecordingResourceStoreTest db;UUID event;VideoNativeEventReceipts receipts;
    @BeforeEach void setup()throws Exception{db=new RecordingResourceStoreTest();db.setup();when(db.identities.transport(db.device)).thenAnswer(call->db.identity);event=UUID.randomUUID();db.jdbc.update("INSERT INTO dashcam_events VALUES(?,?,CURRENT_TIMESTAMP,'SOS','CRITICAL')",event,db.device);try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V100__native_video_event_receipts.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())db.jdbc.execute(sql);}receipts=new VideoNativeEventReceipts(db.jdbc,db.json,db.identities);}
    @AfterEach void close(){db.close();}
    @Test void survivesServiceRestartAndCanonicalisesPayloadWithoutDroppingChangedPayload(){
        var data=new LinkedHashMap<String,Object>();data.put("time","2026-11-28T12:00:00");data.put("latitude",6.5);receipts.remember(db.device,"SOS",data,event);receipts=new VideoNativeEventReceipts(db.jdbc,db.json,db.identities);
        assertEquals(event,receipts.existing(db.device,"SOS",Map.of("latitude",6.5,"time","2026-11-28T12:00:00")));
        assertNull(receipts.existing(db.device,"SOS",Map.of("latitude",6.6,"time","2026-11-28T12:00:00")));assertNull(receipts.existing(db.device,"CRASH",data));
        db.identity=new RecorderIdentityService.Identity(db.device,db.organisation,"999000123456",2,null);assertNull(receipts.existing(db.device,"SOS",data));
    }
    @Test void rollbackDoesNotPoisonAlarmReplay(){var data=Map.<String,Object>of("time","2026-11-28T12:00:00");var tx=new TransactionTemplate(new DataSourceTransactionManager(db.source));assertThrows(IllegalStateException.class,()->tx.execute(status->{receipts.remember(db.device,"SOS",data,event);throw new IllegalStateException("Rollback");}));assertNull(receipts.existing(db.device,"SOS",data));receipts.remember(db.device,"SOS",data,event);assertEquals(event,receipts.existing(db.device,"SOS",data));}
}
