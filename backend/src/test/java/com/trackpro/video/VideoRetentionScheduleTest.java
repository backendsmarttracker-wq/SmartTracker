package com.trackpro.video;

import java.time.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.junit.jupiter.api.Assertions.*;

class VideoRetentionScheduleTest {
    RecordingResourceStoreTest db;VideoRetentionSchedule schedule;Instant now;
    @BeforeEach void setup()throws Exception{db=new RecordingResourceStoreTest();db.setup();try(var input=new org.springframework.core.io.ClassPathResource("db/migration/V95__video_operations.sql").getInputStream()){for(String sql:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())db.jdbc.execute(sql);}schedule=new VideoRetentionSchedule(db.jdbc,new DataSourceTransactionManager(db.source));now=Instant.now();}
    @AfterEach void close(){db.close();}
    @Test void dailySweepsResumeAfterRestartWithoutOverlappingOrRepeatingACompletedDay(){LocalDate day=LocalDate.now();assertNull(schedule.claim(now));schedule.request(day,now);var first=schedule.claim(now.plusSeconds(1));assertNotNull(first);var restarted=new VideoRetentionSchedule(db.jdbc,new DataSourceTransactionManager(db.source));assertNull(restarted.claim(now.plusSeconds(2)));var replacement=restarted.claim(now.plusSeconds(602));assertNotNull(replacement);assertNotEquals(first.lease(),replacement.lease());schedule.finish(first,false,false,now.plusSeconds(603));assertNull(schedule.claim(now.plusSeconds(604)));restarted.finish(replacement,true,true,now.plusSeconds(605));assertNull(schedule.claim(now.plusSeconds(606)));var remaining=schedule.claim(now.plusSeconds(906));assertNotNull(remaining);schedule.finish(remaining,false,false,now.plusSeconds(907));schedule.request(day,now.plusSeconds(908));assertNull(schedule.claim(now.plusSeconds(909)));schedule.request(day.plusDays(1),now.plusSeconds(910));assertNotNull(schedule.claim(now.plusSeconds(911)));}
}
