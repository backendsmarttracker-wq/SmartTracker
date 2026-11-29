package com.trackpro.history;

import static org.junit.jupiter.api.Assertions.*;

import com.trackpro.repository.PlaybackSample;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RouteExportTest {
    private static List<PlaybackSample> route() {
        var samples = new ArrayList<PlaybackSample>();
        Instant start = Instant.parse("2026-11-28T06:00:00Z");
        for (int i = 0; i < 40; i++) {
            double speed = i < 5 || i > 34 ? 0 : 45;
            samples.add(new PlaybackSample(UUID.randomUUID(), start.plusSeconds(30L * i), start.plusSeconds(30L * i + 1),
                    -1.2921 + i * 0.001, 36.8219 + i * 0.001, speed, 45.0, i > 2, 12500, 1000L + i * 300));
        }
        return samples;
    }

    private static RouteExport.Context context() {
        var samples = route();
        return new RouteExport.Context("KDA 123A <&>", samples.get(0).eventTime(), samples.get(samples.size() - 1).eventTime(),
                ZoneId.of("Africa/Nairobi"), samples, RouteAnalysis.analyse(samples), Map.of(), false);
    }

    @Test void everyFormatCarriesTheFullRouteAndEscapesText() throws Exception {
        var ctx = context();
        var csv = new StringWriter(); RouteExport.pointsCsv(ctx, csv);
        assertEquals(41, csv.toString().strip().split("\n").length, "header plus every position");
        var gpx = new StringWriter(); RouteExport.gpx(ctx, gpx);
        assertTrue(gpx.toString().contains("<gpx"));
        int trackPoints = gpx.toString().split("<trkpt").length - 1;
        assertTrue(trackPoints >= 30 && trackPoints <= 40, "trip track points; parked time is a stop waypoint");
        assertFalse(gpx.toString().contains("<&>"), "vehicle name is XML-escaped");
        var kml = new StringWriter(); RouteExport.kml(ctx, kml);
        assertTrue(kml.toString().contains("<kml") && kml.toString().contains("<LineString>"));
        var trips = new StringWriter(); RouteExport.tripsCsv(ctx, trips);
        assertTrue(trips.toString().lines().count() >= 2, "at least one trip row");
        var pdf = new ByteArrayOutputStream(); TripReportPdf.write(ctx, pdf);
        assertTrue(new String(pdf.toByteArray(), 0, 5).startsWith("%PDF-"));
    }

    @Test void analysisFindsTheTripBetweenStops() {
        var result = RouteAnalysis.analyse(route());
        assertEquals(1, result.trips().size());
        assertTrue(result.trips().get(0).distanceM() > 1000);
    }
}
