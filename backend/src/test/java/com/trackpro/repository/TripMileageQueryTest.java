package com.trackpro.repository;

import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class TripMileageQueryTest {
    @Test void computesPositiveTripDeltasAndCapsReadingsAtTripOrPeriodEnd() throws Exception {
        try(var connection=DriverManager.getConnection("jdbc:h2:mem:trip_mileage_"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")){
            var jdbc=new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection,true));
            jdbc.getJdbcTemplate().execute("CREATE TABLE trips (id UUID,device_id UUID,started_at TIMESTAMP WITH TIME ZONE,ended_at TIMESTAMP WITH TIME ZONE)");
            jdbc.getJdbcTemplate().execute("CREATE TABLE devices(id UUID PRIMARY KEY,data_visible_from TIMESTAMP WITH TIME ZONE)");
            jdbc.getJdbcTemplate().execute("CREATE TABLE telemetry_events (id UUID,device_id UUID,odometer_m DOUBLE PRECISION,event_time TIMESTAMP WITH TIME ZONE,received_at TIMESTAMP WITH TIME ZONE)");
            UUID device=UUID.randomUUID(),closed=UUID.randomUUID(),active=UUID.randomUUID(),foreign=UUID.randomUUID();Instant from=Instant.parse("2026-11-10T00:00:00Z");
            jdbc.getJdbcTemplate().update("INSERT INTO devices VALUES(?,NULL)",device);
            jdbc.getJdbcTemplate().update("INSERT INTO trips VALUES (?,?,?,?)",closed,device,Timestamp.from(from),Timestamp.from(from.plusSeconds(4)));
            jdbc.getJdbcTemplate().update("INSERT INTO trips VALUES (?,?,?,?)",active,device,Timestamp.from(from.plusSeconds(4)),null);
            jdbc.getJdbcTemplate().update("INSERT INTO trips VALUES (?,?,?,?)",foreign,device,Timestamp.from(from),null);
            int[] values={1000,1500,100,300,1000,2000,90000};for(int i=0;i<values.length;i++)jdbc.getJdbcTemplate().update("INSERT INTO telemetry_events VALUES (?,?,?,?,?)",UUID.randomUUID(),device,values[i],Timestamp.from(from.plusSeconds(i)),Timestamp.from(from.plusSeconds(i)));
            String sql=TelemetryEventRepository.class.getMethod("aggregateTripMileage",List.class,Instant.class).getAnnotation(Query.class).value();
            var rows=jdbc.queryForList(sql,Map.of("tripIds",List.of(closed,active),"to",Timestamp.from(from.plusSeconds(6))));assertEquals(2,rows.size());
            var first=rows.stream().filter(row->UUID.fromString(row.get("tripId").toString()).equals(closed)).findFirst().orElseThrow();assertEquals(700d,((Number)first.get("distanceM")).doubleValue());assertEquals(4L,((Number)first.get("samples")).longValue());
            var second=rows.stream().filter(row->UUID.fromString(row.get("tripId").toString()).equals(active)).findFirst().orElseThrow();assertEquals(1000d,((Number)second.get("distanceM")).doubleValue());assertEquals(2L,((Number)second.get("samples")).longValue());
        }
    }
}
