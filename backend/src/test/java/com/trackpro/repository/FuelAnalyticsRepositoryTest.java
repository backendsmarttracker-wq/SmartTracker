package com.trackpro.repository;

import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class FuelAnalyticsRepositoryTest {
    @Test void separatesChangesFromUseAndHonoursScopeAndPeriod() throws Exception {
        try (var connection=DriverManager.getConnection("jdbc:h2:mem:fuel_"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")) {
            var jdbc=new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection,true));
            jdbc.getJdbcTemplate().execute("CREATE TABLE devices (id UUID, tank_capacity_liters DOUBLE PRECISION,organisation_id UUID,data_visible_from TIMESTAMP,archived_at TIMESTAMP WITH TIME ZONE,fuel_configuration_at TIMESTAMP WITH TIME ZONE,fuel_subtract_drains BOOLEAN DEFAULT true)");
            jdbc.getJdbcTemplate().execute("CREATE TABLE fuel_readings (id UUID, device_id UUID, event_time TIMESTAMP WITH TIME ZONE, received_at TIMESTAMP WITH TIME ZONE, fuel_liters DOUBLE PRECISION)");
            UUID account=UUID.randomUUID();
            jdbc.getJdbcTemplate().execute("CREATE TABLE fuel_detections (id UUID,device_id UUID,organisation_id UUID,event_time TIMESTAMP WITH TIME ZONE,before_liters DOUBLE PRECISION,after_liters DOUBLE PRECISION,volume_liters DOUBLE PRECISION,event_type VARCHAR,status VARCHAR,baseline_at TIMESTAMP WITH TIME ZONE,last_sample_at TIMESTAMP WITH TIME ZONE)");
            UUID sensor=UUID.randomUUID(),other=UUID.randomUUID(),single=UUID.randomUUID();
            for(var id:List.of(sensor,other,single))jdbc.getJdbcTemplate().update("INSERT INTO devices(id,tank_capacity_liters,organisation_id) VALUES (?,?,?)",id,100,account);
            Instant from=Instant.parse("2026-11-10T00:00:00Z"),to=from.plusSeconds(6);
            double[] samples={80,78,98,96,76,75};
            for(int i=0;i<samples.length;i++)insert(jdbc,sensor,from.plusSeconds(i),samples[i]);
            insert(jdbc,sensor,to,0);insert(jdbc,sensor,from.minusSeconds(1),0);
            insert(jdbc,other,from,999);insert(jdbc,single,from,20);
            jdbc.getJdbcTemplate().update("INSERT INTO fuel_detections(id,device_id,organisation_id,event_time,before_liters,after_liters,volume_liters,event_type,status) VALUES(?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),sensor,account,Timestamp.from(from.plusSeconds(2)),78,98,20,"REFUEL","CONFIRMED");
            jdbc.getJdbcTemplate().update("INSERT INTO fuel_detections(id,device_id,organisation_id,event_time,before_liters,after_liters,volume_liters,event_type,status) VALUES(?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),sensor,account,Timestamp.from(from.plusSeconds(4)),96,76,20,"DRAIN","CONFIRMED");
            var repository=new FuelAnalyticsRepository(jdbc);
            var summaries=repository.summaries(List.of(sensor),from,to);
            assertEquals(1,summaries.size());var summary=summaries.get(0);
            assertEquals(6,summary.samples());assertEquals(20,summary.refuelLiters());assertEquals(20,summary.drainLiters());assertEquals(5,summary.usedLiters());
            var events=repository.events(List.of(sensor),from,to);
            assertEquals(2,events.size());assertEquals(-20,events.get(0).changeLiters());assertEquals(20,events.get(1).changeLiters());
            jdbc.getJdbcTemplate().update("UPDATE devices SET fuel_subtract_drains=false WHERE id=?",sensor);
            assertEquals(25,repository.summaries(List.of(sensor),from,to).get(0).usedLiters());
            jdbc.getJdbcTemplate().update("UPDATE devices SET fuel_subtract_drains=true WHERE id=?",sensor);
            assertEquals(3,repository.summaries(List.of(sensor),from.plusSeconds(2),to).get(0).usedLiters(),"a fill already included in the opening sample must not be counted twice");
            assertNull(repository.summaries(List.of(single),from,to).get(0).usedLiters());
            assertTrue(repository.events(List.of(),from,to).isEmpty());
            jdbc.getJdbcTemplate().update("UPDATE fuel_detections SET status='FALSE' WHERE event_type='REFUEL'");
            assertEquals(0,repository.summaries(List.of(sensor),from,to).get(0).refuelLiters());
            assertNull(repository.summaries(List.of(sensor),from,to).get(0).usedLiters(),"inconsistent balance is unknown rather than zero");
            insert(jdbc,single,from.plusSeconds(3),5);
            assertNull(repository.summaries(List.of(single),from,to).get(0).usedLiters(),"a large unexplained drop is not engine consumption");
            insert(jdbc,sensor,from.plusSeconds(3),-4);
            assertFalse(repository.summaries(List.of(sensor),from,to).get(0).complete(),"invalid samples remain coverage evidence");
        }
    }
    private static void insert(NamedParameterJdbcTemplate jdbc,UUID sensor,Instant time,double liters){
        jdbc.getJdbcTemplate().update("INSERT INTO fuel_readings VALUES (?,?,?,?,?)",UUID.randomUUID(),sensor,Timestamp.from(time),Timestamp.from(time),liters);
    }
}
