package com.trackpro.repository;

import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class MileageQueryTest {
    @Test void aggregatesPositiveDeltasWithinPeriodAndDeviceScope() throws Exception {
        // This test opens only its own in-memory database and never starts the application.
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:mileage_" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")) {
            var jdbc = new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.getJdbcTemplate().execute("CREATE TABLE telemetry_events (id UUID, device_id UUID, odometer_m DOUBLE PRECISION, event_time TIMESTAMP WITH TIME ZONE, received_at TIMESTAMP WITH TIME ZONE)");
            UUID first = UUID.randomUUID(), second = UUID.randomUUID();
            jdbc.getJdbcTemplate().execute("CREATE TABLE devices(id UUID PRIMARY KEY,data_visible_from TIMESTAMP WITH TIME ZONE,archived_at TIMESTAMP WITH TIME ZONE)");
            jdbc.getJdbcTemplate().update("INSERT INTO devices VALUES(?,NULL),(?,NULL)",first,second);
            Instant start = Instant.parse("2026-11-10T00:00:00Z");
            int[] odometers = {1000, 1500, 100, 300};
            for (int i = 0; i < odometers.length; i++) {
                jdbc.getJdbcTemplate().update("INSERT INTO telemetry_events VALUES (?, ?, ?, ?, ?)", UUID.randomUUID(), first, odometers[i], Timestamp.from(start.plusSeconds(i)), Timestamp.from(start.plusSeconds(i)));
            }
            jdbc.getJdbcTemplate().update("INSERT INTO telemetry_events VALUES (?, ?, ?, ?, ?)", UUID.randomUUID(), second, 900000, Timestamp.from(start), Timestamp.from(start));
            jdbc.getJdbcTemplate().update("INSERT INTO telemetry_events VALUES (?, ?, ?, ?, ?)", UUID.randomUUID(), first, 999999, Timestamp.from(start.plusSeconds(86400)), Timestamp.from(start.plusSeconds(86400)));
            String sql = TelemetryEventRepository.class.getMethod("aggregateMileage", List.class, Instant.class, Instant.class).getAnnotation(Query.class).value();
            var rows = jdbc.queryForList(sql, Map.of("deviceIds", List.of(first), "from", Timestamp.from(start), "to", Timestamp.from(start.plusSeconds(86400))));
            assertEquals(1, rows.size()); assertEquals(first, rows.get(0).get("deviceId"));
            assertEquals(700d, ((Number)rows.get(0).get("distanceM")).doubleValue());
            assertEquals(4L, ((Number)rows.get(0).get("sampleCount")).longValue());
        }
    }
}
