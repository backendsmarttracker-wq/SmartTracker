package com.trackpro;

import com.trackpro.dto.device.DeviceDto;
import com.trackpro.licensing.DeviceLicenceGate;
import com.trackpro.model.DeviceEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.service.DeviceDirectoryService;
import com.trackpro.service.FuelOverviewService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Overview figures from known readings: latest level, tank total, consumption without drains, refuels, km/L, bands. */
@SpringBootTest @ActiveProfiles("test")
class FuelOverviewServiceTest {
    @Autowired DeviceRepository devices;
    @Autowired JdbcTemplate jdbc;
    @Autowired NamedParameterJdbcTemplate named;

    UUID device(String name) {
        var row = new DeviceEntity();
        row.setImei("66" + String.format("%013d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10_000_000_000_000L)));
        row.setName(name);
        return devices.saveAndFlush(row).getId();
    }

    DeviceDto sensor(UUID id, UUID gateway, String vehicle, Double capacity) {
        return new DeviceDto(id, "x", "Fuel sensor", "Fuel sensor", null, null, "Online", Instant.now(), null, null, null, null, null,
                gateway, vehicle, null, capacity, null, null, null, null);
    }

    void reading(UUID device, Instant at, double litres) {
        jdbc.update("INSERT INTO fuel_readings(id,device_id,event_time,received_at,fuel_liters) VALUES(?,?,?,?,?)",
                UUID.randomUUID(), device, Timestamp.from(at), Timestamp.from(at), litres);
    }

    @Test void computesFleetFiguresFromReadings() {
        jdbc.execute("ALTER TABLE trips ADD COLUMN IF NOT EXISTS route_distance_m DOUBLE PRECISION");
        UUID truck = device("Truck"), van = device("Van");
        UUID truckSensor = device("Truck tank"), vanSensor = device("Van tank");
        Instant now = Instant.now(), t0 = now.minus(Duration.ofDays(2));
        // Truck (200 L tank): 150 → 145 → 140 consumed 10 L in normal steps, a 40 L drop in one step (a drain,
        // excluded from consumption), then a 60 L refuel.
        reading(truckSensor, t0, 150);
        reading(truckSensor, t0.plusSeconds(600), 145);
        reading(truckSensor, t0.plusSeconds(1200), 140);
        reading(truckSensor, t0.plusSeconds(1800), 100);
        reading(truckSensor, t0.plusSeconds(2400), 160);
        // Van (100 L tank): 12 L left, i.e. 12% (critical).
        reading(vanSensor, t0, 12);
        jdbc.update("INSERT INTO trips(id,device_id,started_at,status,created_at,route_distance_m) VALUES(?,?,?,?,?,?)",
                UUID.randomUUID(), truck, Timestamp.from(t0.plusSeconds(100)), "COMPLETED", Timestamp.from(now), 100_000.0);

        DeviceDirectoryService directory = mock(DeviceDirectoryService.class);
        when(directory.page(any(), anyString(), any(), eq("sensors"))).thenReturn(new PageImpl<>(List.of(
                sensor(truckSensor, truck, "Truck", 200.0), sensor(vanSensor, van, "Van", 100.0))));
        DeviceLicenceGate licences = mock(DeviceLicenceGate.class);
        when(licences.permitted(anyCollection(), eq("fuel"))).thenReturn(Set.of(truckSensor, vanSensor));

        var result = new FuelOverviewService(directory, licences, named).overview(now.minus(Duration.ofDays(30)), now.plusSeconds(60), null);
        var summary = result.summary();
        assertEquals(2, summary.vehiclesReporting());
        assertEquals(172.0, summary.fuelInTanksL(), "latest litres: 160 + 12");
        assertEquals(46.0, summary.avgFuelPct(), "(80% + 12%) / 2");
        assertEquals(10.0, summary.consumedL(), "ordinary drops only; the 40 L drain is excluded");
        assertEquals(60.0, summary.refuelledL());
        assertEquals(1, summary.refuelCount());
        assertEquals(100.0, summary.distanceKm());
        assertEquals(10.0, summary.fleetKmPerL(), "100 km / 10 L");
        assertEquals(1, summary.lowFuelVehicles());
        assertEquals(1, result.bands().stream().filter(b -> b.key().equals("critical")).findFirst().orElseThrow().count());
        assertEquals(1, result.bands().stream().filter(b -> b.key().equals("full")).findFirst().orElseThrow().count(), "80% is in the 75 to 100% band");
        assertEquals(1, result.criticalTotal());
        assertEquals("Van", result.critical().get(0).vehicle());
    }

    @Test void noSensorsGivesAnEmptyOverview() {
        DeviceDirectoryService directory = mock(DeviceDirectoryService.class);
        when(directory.page(any(), anyString(), any(), eq("sensors"))).thenReturn(new PageImpl<>(List.of()));
        var result = new FuelOverviewService(directory, mock(DeviceLicenceGate.class), named).overview(null, null, null);
        assertEquals(0, result.summary().vehiclesReporting());
        assertNull(result.summary().avgFuelPct());
        assertNull(result.summary().fleetKmPerL());
        assertEquals(5, result.bands().size());
    }
}
