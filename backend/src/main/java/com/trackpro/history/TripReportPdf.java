package com.trackpro.history;

import com.trackpro.repository.PlaybackSample;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Trip report: summary tiles, a route sketch coloured by speed, the trip list and the stop list. */
public final class TripReportPdf {
    private static final int INK = 0x0F172A, MUTED = 0x64748B, LINE = 0xE2E8F0, SOFT = 0xF1F5F9, BRAND = 0x1D4ED8, WHITE = 0xFFFFFF;
    private static final int[] BAND_RGB = {0x16A34A, 0xEAB308, 0xF97316, 0xDC2626};
    private static final float MARGIN = 36, RIGHT = SimplePdf.WIDTH - MARGIN, BOTTOM = SimplePdf.HEIGHT - 48;

    private TripReportPdf() {}

    public static void write(RouteExport.Context context, OutputStream out) throws IOException {
        var pdf = new SimplePdf().newPage();
        var zone = context.zone();
        var summary = context.analysis().summary();
        var day = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);
        var time = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

        pdf.fill(0, 0, SimplePdf.WIDTH, 86, BRAND);
        pdf.text(MARGIN, 36, "Trip report", 20, true, WHITE);
        pdf.text(MARGIN, 56, SimplePdf.fit(context.vehicle(), 360, 12, true), 12, true, WHITE);
        pdf.text(MARGIN, 73, RouteExport.period(context), 9, false, 0xDBEAFE);
        pdf.textRight(RIGHT, 36, "Generated " + day.format(Instant.now().atZone(zone)), 8, false, 0xDBEAFE);

        float y = 106;
        String[][] tiles = {
            {"Distance", RouteExport.number(summary.distanceM() / 1000d, 1) + " km"},
            {"Driving time", RouteExport.duration(summary.movingSeconds())},
            {"Idle time", RouteExport.duration(summary.idleSeconds())},
            {"Stopped time", RouteExport.duration(summary.stoppedSeconds())},
            {"Trips", String.valueOf(summary.tripCount())},
            {"Stops", String.valueOf(summary.stopCount())},
            {"Max speed", RouteExport.number(summary.maxSpeedKph(), 0) + " km/h"},
            {"Average speed", RouteExport.number(summary.averageSpeedKph(), 0) + " km/h"},
        };
        float tileW = (RIGHT - MARGIN - 3 * 8) / 4, tileH = 44;
        for (int i = 0; i < tiles.length; i++) {
            float x = MARGIN + (i % 4) * (tileW + 8), top = y + (i / 4) * (tileH + 8);
            pdf.fill(x, top, tileW, tileH, SOFT);
            pdf.text(x + 10, top + 16, tiles[i][0], 8, false, MUTED);
            pdf.text(x + 10, top + 34, tiles[i][1], 13, true, INK);
        }
        y += 2 * tileH + 8 + 18;
        if (context.truncated()) {
            pdf.text(MARGIN, y, "This period has more than " + PlaybackReader.SCAN_LIMIT + " positions; the report covers the first "
                    + PlaybackReader.SCAN_LIMIT + ".", 8, true, 0xB91C1C);
            y += 14;
        }

        float mapH = 250;
        sketch(pdf, context, MARGIN, y, RIGHT - MARGIN, mapH);
        y += mapH + 10;
        String[] legend = {"0-40 km/h", "41-80", "81-110", "over 110"};
        float lx = MARGIN;
        for (int b = 0; b < legend.length; b++) {
            pdf.fill(lx, y - 4, 14, 3, BAND_RGB[b]);
            pdf.text(lx + 18, y, legend[b], 7.5f, false, MUTED);
            lx += 22 + SimplePdf.width(legend[b], 7.5f, false) + 12;
        }
        pdf.dot(lx + 4, y - 3, 3, 0x16A34A);
        pdf.text(lx + 11, y, "Start", 7.5f, false, MUTED);
        pdf.dot(lx + 42, y - 3, 3, 0xDC2626);
        pdf.text(lx + 49, y, "End", 7.5f, false, MUTED);
        pdf.dot(lx + 76, y - 3, 2.5f, INK);
        pdf.text(lx + 83, y, "Stop", 7.5f, false, MUTED);
        pdf.textRight(RIGHT, y, "Route sketch without a basemap", 7.5f, false, MUTED);
        y += 26;

        // Trip list
        float[] cols = {MARGIN, MARGIN + 22, MARGIN + 78, MARGIN + 134, MARGIN + 356, MARGIN + 404, MARGIN + 452, RIGHT};
        String[] heads = {"#", "Start", "End", "From / to", "Distance", "Duration", "Idle", "Max / avg km/h"};
        float[] rights = {0, 0, 0, 0, cols[5] - 8, cols[6] - 8, cols[7] - 64, RIGHT};
        y = section(pdf, y, "Trips (" + context.analysis().trips().size() + ")");
        y = header(pdf, y, cols, heads, rights);
        var trips = context.analysis().trips();
        if (trips.isEmpty()) { pdf.text(MARGIN, y + 12, "No trips were recorded in this period.", 9, false, MUTED); y += 24; }
        for (var t : trips) {
            if (y + 30 > BOTTOM) { pdf.newPage(); y = header(pdf, MARGIN + 10, cols, heads, rights); }
            String from = place(context, t.startLatitude(), t.startLongitude());
            String to = place(context, t.endLatitude(), t.endLongitude());
            float base = y + 12;
            pdf.text(cols[0], base, String.valueOf(t.number()), 8, true, INK);
            pdf.text(cols[1], base, time.format(t.start().atZone(zone)), 8, false, INK);
            pdf.text(cols[2], base, time.format(t.end().atZone(zone)), 8, false, INK);
            float placeW = cols[4] - cols[3] - 8;
            pdf.text(cols[3], base, SimplePdf.fit(from, placeW, 8, false), 8, false, INK);
            pdf.text(cols[3], base + 11, SimplePdf.fit(to, placeW, 8, false), 8, false, MUTED);
            pdf.textRight(cols[5] - 8, base, RouteExport.number(t.distanceM() / 1000d, 1) + " km", 8, false, INK);
            pdf.textRight(cols[6] - 8, base, RouteExport.duration(t.durationSeconds()), 8, false, INK);
            pdf.textRight(cols[7] - 64, base, RouteExport.duration(t.idleSeconds()), 8, false, INK);
            pdf.textRight(cols[7], base, RouteExport.number(t.maxSpeedKph(), 0) + " / " + RouteExport.number(t.averageSpeedKph(), 0), 8, false, INK);
            y += 26;
            pdf.line(MARGIN, y, RIGHT, y, LINE, 0.5f);
        }

        // Stop list
        var stops = context.analysis().stops().stream().filter(stop -> stop.kind() != RouteAnalysis.StopKind.GAP).toList();
        float[] stopCols = {MARGIN, MARGIN + 60, MARGIN + 160, MARGIN + 230, RIGHT};
        String[] stopHeads = {"Type", "From", "Duration", "Location", ""};
        y += 18;
        if (y + 60 > BOTTOM) { pdf.newPage(); y = MARGIN + 10; }
        y = section(pdf, y, "Stops and idling (" + stops.size() + ")");
        y = header(pdf, y, stopCols, stopHeads, null);
        if (stops.isEmpty()) pdf.text(MARGIN, y + 12, "No stops in this period.", 9, false, MUTED);
        for (var stop : stops) {
            if (y + 18 > BOTTOM) { pdf.newPage(); y = header(pdf, MARGIN + 10, stopCols, stopHeads, null); }
            float base = y + 12;
            pdf.text(stopCols[0], base, stop.kind() == RouteAnalysis.StopKind.IDLE ? (stop.withinTrip() ? "Idle (trip)" : "Idle") : "Stop", 8, false, INK);
            pdf.text(stopCols[1], base, time.format(stop.start().atZone(zone)), 8, false, INK);
            pdf.text(stopCols[2], base, RouteExport.duration(stop.durationSeconds()), 8, false, INK);
            pdf.text(stopCols[3], base, SimplePdf.fit(place(context, stop.latitude(), stop.longitude()), RIGHT - stopCols[3], 8, false), 8, false, INK);
            y += 17;
            pdf.line(MARGIN, y, RIGHT, y, LINE, 0.5f);
        }

        int count = pdf.pageCount();
        for (int i = 0; i < count; i++) {
            pdf.onPage(i);
            pdf.text(MARGIN, SimplePdf.HEIGHT - 22, SimplePdf.fit(context.vehicle(), 300, 7.5f, false), 7.5f, false, MUTED);
            pdf.textRight(RIGHT, SimplePdf.HEIGHT - 22, "Page " + (i + 1) + " of " + count, 7.5f, false, MUTED);
        }
        pdf.write(out);
    }

    private static String place(RouteExport.Context context, double latitude, double longitude) {
        String address = context.address(latitude, longitude);
        return address != null && !address.isBlank() ? address
                : RouteExport.number(latitude, 5) + ", " + RouteExport.number(longitude, 5);
    }

    private static float section(SimplePdf pdf, float y, String title) {
        pdf.text(MARGIN, y, title, 11, true, INK);
        return y + 8;
    }

    /** Column titles; a column with a right edge is right-aligned to it. */
    private static float header(SimplePdf pdf, float y, float[] cols, String[] heads, float[] rightEdges) {
        pdf.fill(MARGIN, y, RIGHT - MARGIN, 16, SOFT);
        for (int i = 0; i < heads.length; i++) {
            if (heads[i].isEmpty()) continue;
            if (rightEdges != null && rightEdges[i] > 0) pdf.textRight(rightEdges[i], y + 11, heads[i], 7.5f, true, MUTED);
            else pdf.text(cols[i], y + 11, heads[i], 7.5f, true, MUTED);
        }
        return y + 18;
    }

    /** Web Mercator projection of the route into the box, coloured by speed band, with start, end and stop dots. */
    static void sketch(SimplePdf pdf, RouteExport.Context context, float x, float y, float w, float h) {
        pdf.fill(x, y, w, h, 0xF8FAFC);
        pdf.stroke(x, y, w, h, LINE, 0.75f);
        List<PlaybackSample> samples = context.samples();
        if (samples.isEmpty()) {
            pdf.text(x + w / 2 - SimplePdf.width("No positions in this period", 10, false) / 2, y + h / 2, "No positions in this period", 10, false, MUTED);
            return;
        }
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double[] px = new double[samples.size()], py = new double[samples.size()];
        for (int i = 0; i < samples.size(); i++) {
            var s = samples.get(i);
            px[i] = (s.longitude() + 180) / 360;
            double sin = Math.sin(Math.toRadians(Math.max(-85, Math.min(85, s.latitude()))));
            py[i] = 0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI);
            minX = Math.min(minX, px[i]); maxX = Math.max(maxX, px[i]); minY = Math.min(minY, py[i]); maxY = Math.max(maxY, py[i]);
        }
        float pad = 18;
        double spanX = Math.max(maxX - minX, 1e-7), spanY = Math.max(maxY - minY, 1e-7);
        double scale = Math.min((w - 2 * pad) / spanX, (h - 2 * pad) / spanY);
        double offX = x + (w - spanX * scale) / 2, offY = y + (h - spanY * scale) / 2;
        // Long routes are thinned for drawing (the CSV, GPX and KML keep every fix).
        int step = Math.max(1, samples.size() / 6000);
        float[] buffer = new float[2 * (samples.size() + 2)];
        for (int[] part : RouteExport.segments(samples, 0, samples.size() - 1)) {
            int count = 0, band = -1;
            for (int i = part[0]; i <= part[1]; i++) {
                if (i != part[0] && i != part[1] && (i - part[0]) % step != 0) continue;
                int next = RouteExport.band(RouteAnalysis.speed(samples.get(i)));
                float sx = (float) (offX + (px[i] - minX) * scale), sy = (float) (offY + (py[i] - minY) * scale);
                if (band >= 0 && next != band) {
                    buffer[count * 2] = sx; buffer[count * 2 + 1] = sy; count++;
                    pdf.polyline(buffer, count, BAND_RGB[band], 2.2f, false);
                    buffer[0] = sx; buffer[1] = sy; count = 1;
                } else {
                    buffer[count * 2] = sx; buffer[count * 2 + 1] = sy; count++;
                }
                band = next;
            }
            if (band >= 0) pdf.polyline(buffer, count, BAND_RGB[band], 2.2f, false);
        }
        for (var stop : context.analysis().stops()) {
            if (stop.kind() == RouteAnalysis.StopKind.GAP) continue;
            int i = stop.startIndex();
            pdf.dot((float) (offX + (px[i] - minX) * scale), (float) (offY + (py[i] - minY) * scale), 2.5f,
                    stop.kind() == RouteAnalysis.StopKind.IDLE ? 0xD97706 : INK);
        }
        int last = samples.size() - 1;
        pdf.dot((float) (offX + (px[0] - minX) * scale), (float) (offY + (py[0] - minY) * scale), 4, 0x16A34A);
        pdf.dot((float) (offX + (px[last] - minX) * scale), (float) (offY + (py[last] - minY) * scale), 4, 0xDC2626);
        double degree = RouteAnalysis.haversine(samples.get(0).latitude(), 0, samples.get(0).latitude(), 1); // one degree of longitude here
        double perPoint = degree * 360 / scale;                                                              // metres per drawn point
        double target = perPoint * 80, nice = Math.pow(10, Math.floor(Math.log10(Math.max(target, 1))));
        for (double candidate : new double[]{nice, nice * 2, nice * 5}) if (candidate <= target) nice = candidate;
        float bar = (float) (nice / perPoint);
        if (bar > 4 && Double.isFinite(bar)) {
            float bx = x + 10, by = y + h - 12;
            pdf.line(bx, by, bx + bar, by, INK, 1.5f);
            pdf.text(bx + bar + 5, by + 3, nice >= 1000 ? RouteExport.number(nice / 1000, nice >= 10000 ? 0 : 1) + " km" : Math.round(nice) + " m", 7, false, INK);
        }
    }
}
