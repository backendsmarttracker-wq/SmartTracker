package com.trackpro.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.model.DeviceEntity;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class GpsOdometerTest {
    private final Instant start = Instant.parse("2026-11-24T08:00:00Z");

    @Test
    void accumulatesDrivenDistanceAndIgnoresDriftAndJumps() {
        var device = new DeviceEntity();
        TelemetryService.advanceGpsOdometer(device, 6.5000, 3.3500, 0d, true, start);
        assertThat(device.getGpsOdometerM()).isZero();
        // ~1.11 km north in one minute (~67 km/h).
        TelemetryService.advanceGpsOdometer(device, 6.5100, 3.3500, 60d, true, start.plusSeconds(60));
        assertThat(device.getGpsOdometerM()).isBetween(1100L, 1125L);
        // Parked drift of a few metres is ignored.
        TelemetryService.advanceGpsOdometer(device, 6.51001, 3.35001, 0d, true, start.plusSeconds(120));
        // An invalid fix and an out-of-order record are ignored.
        TelemetryService.advanceGpsOdometer(device, 7.0, 3.35, 50d, false, start.plusSeconds(150));
        TelemetryService.advanceGpsOdometer(device, 6.6, 3.35, 50d, true, start.plusSeconds(30));
        long afterDrift = device.getGpsOdometerM();
        assertThat(afterDrift).isBetween(1100L, 1125L);
        // A 100 km jump in 10 seconds is a glitch: no distance added.
        TelemetryService.advanceGpsOdometer(device, 7.4100, 3.3500, 60d, true, start.plusSeconds(130));
        assertThat(device.getGpsOdometerM()).isEqualTo(afterDrift);
    }
}
