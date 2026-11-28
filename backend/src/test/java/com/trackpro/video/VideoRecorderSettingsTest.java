package com.trackpro.video;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
class VideoRecorderSettingsTest {
    RecordingResourceStoreTest db;VideoRecorderSettings settings;
    @BeforeEach void setup()throws Exception{
        db=new RecordingResourceStoreTest();db.setup();for(String name:List.of("V93__video_event_operations.sql","V94__video_camera_settings.sql"))try(var input=new org.springframework.core.io.ClassPathResource("db/migration/"+name).getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank()&&!sql.stripLeading().startsWith("CREATE INDEX")&&!sql.stripLeading().startsWith("INSERT INTO alert_rules"))db.jdbc.execute(sql);}
        settings=new VideoRecorderSettings(db.jdbc,db.identities,db.commands,db.json,new DataSourceTransactionManager(db.source));
    }
    @AfterEach void close(){db.close();}
    VideoRecorderSettings.Settings configuration(String profile){return new VideoRecorderSettings.Settings(profile,"UTC",List.of(new VideoRecorderSettings.Channel(1,"Road","ROAD",true)),List.of(),1024L*1024*1024,80);}
    @Test void configuredChannelsAndSafeReadbacksRemainBoundToCurrentOwnership(){settings.save(db.device,configuration("STANDARD"));assertEquals("Road",settings.get(db.device).channels().get(0).label());settings.received(db.identity,Map.of("parameters",List.of(Map.of("id",0x29L,"valueHex","0000001e"),Map.of("id",0x13L,"valueHex","abcdef"))));assertEquals(1,settings.get(db.device).parameters().size());db.identity=new RecorderIdentityService.Identity(db.device,UUID.randomUUID(),"999000123456",2,null);assertTrue(settings.get(db.device).parameters().isEmpty());assertEquals("Channel 1",settings.get(db.device).channels().get(0).label());}
    @Test void adasWritesRequireAConfirmedLayoutAndPreserveUnchangedFirmwareBytes(){var patch=new VideoRecorderSettings.AlarmPatch(UUID.randomUUID(),"ADAS","FORWARD_COLLISION",30,15,2,10);settings.save(db.device,configuration("STANDARD"));assertThrows(com.trackpro.exception.BadRequestException.class,()->settings.alarm(db.device,patch));settings.save(db.device,configuration("JSATL12"));assertThrows(com.trackpro.exception.BadRequestException.class,()->settings.alarm(db.device,patch));byte[] previous=new byte[47];Arrays.fill(previous,(byte)7);settings.received(db.identity,Map.of("parameters",List.of(Map.of("id",0xf364L,"valueHex",HexFormat.of().formatHex(previous)))));var sent=settings.alarm(db.device,patch);assertEquals(0x8103,sent.messageId());assertFalse(sent.arguments().contains(HexFormat.of().formatHex(previous)));assertTrue(sent.arguments().contains("masked"));assertEquals(7,previous[0]);}
    @Test void completeParameterListsKeepUnknownCredentialsMasked(){var bytes=new com.trackpro.mettax.MettaCodec.Writer().u16(1).u8(255);for(int n=0;n<255;n++)bytes.u32(1000+n).u8(1).u8(7);var reply=RecorderProtocol.parameterReply(bytes.array());assertEquals(255,((List<?>)reply.get("parameterIds")).size());assertTrue(((List<?>)reply.get("parameters")).isEmpty());assertEquals("[masked]",reply.get("values"));}
}
