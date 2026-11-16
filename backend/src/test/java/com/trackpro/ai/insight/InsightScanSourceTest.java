package com.trackpro.ai.insight;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class InsightScanSourceTest {
    final JdbcTemplate jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa",""));
    final InsightScanSource source=new InsightScanSource(new NamedParameterJdbcTemplate(jdbc));
    InsightScanSourceTest(){
        jdbc.execute("CREATE TABLE devices(id UUID PRIMARY KEY,device_type VARCHAR(50),data_visible_from TIMESTAMP)");
        jdbc.execute("CREATE TABLE maintenance_records(id UUID PRIMARY KEY)");
        jdbc.execute("CREATE TABLE device_alerts(device_id UUID,alert_type VARCHAR(64),severity VARCHAR(32),alert_time TIMESTAMP WITH TIME ZONE)");
    }
    @Test void keysetReadsEveryVehicleBeyondTwoPagesAndExcludesAccessories(){
        for(int i=0;i<201;i++)jdbc.update("INSERT INTO devices(id,device_type) VALUES(?,?)",UUID.randomUUID(),"Tracker");
        for(String type:List.of(" Fuel sensor ","Dashcam"))jdbc.update("INSERT INTO devices(id,device_type) VALUES(?,?)",UUID.randomUUID(),type);
        var first=source.next(null,false);var second=source.next(first.get(99),false);var third=source.next(second.get(99),false);
        assertEquals(100,first.size());assertEquals(100,second.size());assertEquals(1,third.size());
        var ids=new HashSet<>(first);ids.addAll(second);ids.addAll(third);assertEquals(201,ids.size());assertTrue(source.next(third.get(0),false).isEmpty());
    }
    @Test void aggregatesAllEventsInsteadOfReportingOnlyTheFirst500AndRejectsForeignDevices(){
        var vehicle=UUID.randomUUID();var foreign=UUID.randomUUID();var now=Instant.now();
        for(UUID id:List.of(vehicle,foreign))jdbc.update("INSERT INTO devices(id,device_type) VALUES(?,?)",id,"Tracker");
        for(int i=0;i<601;i++)jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?)",vehicle,"OVERSPEED",i==0?"CRITICAL":"MEDIUM",java.sql.Timestamp.from(now.minusSeconds(1)));
        jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?)",foreign,"OVERSPEED","HIGH",java.sql.Timestamp.from(now.minusSeconds(1)));
        jdbc.update("INSERT INTO device_alerts VALUES(?,?,?,?)",vehicle,"OVERSPEED","HIGH",java.sql.Timestamp.from(now.minusSeconds(90000)));
        var rows=source.alerts(List.of(vehicle),now.minusSeconds(86400),now);assertEquals(1,rows.size());assertEquals(601,rows.get(0).count());assertEquals("CRITICAL",rows.get(0).severity());assertEquals(vehicle,rows.get(0).deviceId());
    }
    @Test void rejectsOversizedBatchesAndSupportsIndependentWorkOrderCursor(){
        var first=UUID.randomUUID();jdbc.update("INSERT INTO maintenance_records VALUES(?)",first);
        assertEquals(List.of(first),source.next(null,true));assertTrue(source.next(first,true).isEmpty());
        assertThrows(IllegalArgumentException.class,()->source.lock(Collections.nCopies(101,first),false));
        assertThrows(IllegalArgumentException.class,()->source.alerts(Collections.nCopies(101,first),Instant.now(),Instant.now()));
    }
}
