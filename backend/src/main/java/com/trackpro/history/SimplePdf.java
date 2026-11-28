package com.trackpro.history;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;

/**
 * A small PDF 1.4 writer for generated reports: A4 pages, the standard Helvetica faces (WinAnsi), filled rectangles,
 * lines, polylines and dots. Coordinates are points from the top-left corner of the page.
 */
public final class SimplePdf {
    public static final float WIDTH = 595.28f, HEIGHT = 841.89f;
    private static final Charset WIN_ANSI = Charset.forName("windows-1252");
    private final List<StringBuilder> pages = new ArrayList<>();
    private StringBuilder page;

    public SimplePdf newPage() {
        page = new StringBuilder();
        pages.add(page);
        return this;
    }

    public int pageCount() {
        return pages.size();
    }

    /** Switch drawing to an earlier page (for footers once the page count is known). */
    public SimplePdf onPage(int index) {
        page = pages.get(index);
        return this;
    }

    public SimplePdf fill(float x, float y, float w, float h, int rgb) {
        page.append(color(rgb, false)).append(f(x)).append(' ').append(f(HEIGHT - y - h)).append(' ').append(f(w)).append(' ')
                .append(f(h)).append(" re f\n");
        return this;
    }

    public SimplePdf stroke(float x, float y, float w, float h, int rgb, float width) {
        page.append(color(rgb, true)).append(f(width)).append(" w ").append(f(x)).append(' ').append(f(HEIGHT - y - h)).append(' ')
                .append(f(w)).append(' ').append(f(h)).append(" re S\n");
        return this;
    }

    public SimplePdf line(float x1, float y1, float x2, float y2, int rgb, float width) {
        page.append(color(rgb, true)).append(f(width)).append(" w ").append(f(x1)).append(' ').append(f(HEIGHT - y1)).append(" m ")
                .append(f(x2)).append(' ').append(f(HEIGHT - y2)).append(" l S\n");
        return this;
    }

    /** Open polyline through {@code xy} pairs, with round joins and caps. */
    public SimplePdf polyline(float[] xy, int count, int rgb, float width, boolean dashed) {
        if (count < 2) return this;
        page.append("q 1 J 1 j ").append(dashed ? "[3 3] 0 d " : "").append(color(rgb, true)).append(f(width)).append(" w ");
        for (int i = 0; i < count; i++)
            page.append(f(xy[i * 2])).append(' ').append(f(HEIGHT - xy[i * 2 + 1])).append(i == 0 ? " m " : " l ");
        page.append("S Q\n");
        return this;
    }

    /** Filled circle with a white ring. */
    public SimplePdf dot(float x, float y, float r, int rgb) {
        circle(x, y, r + 1.5f, 0xFFFFFF);
        return circle(x, y, r, rgb);
    }

    private SimplePdf circle(float x, float y, float r, int rgb) {
        float k = 0.5523f * r, cy = HEIGHT - y;
        page.append(color(rgb, false))
                .append(f(x + r)).append(' ').append(f(cy)).append(" m ")
                .append(f(x + r)).append(' ').append(f(cy + k)).append(' ').append(f(x + k)).append(' ').append(f(cy + r)).append(' ').append(f(x)).append(' ').append(f(cy + r)).append(" c ")
                .append(f(x - k)).append(' ').append(f(cy + r)).append(' ').append(f(x - r)).append(' ').append(f(cy + k)).append(' ').append(f(x - r)).append(' ').append(f(cy)).append(" c ")
                .append(f(x - r)).append(' ').append(f(cy - k)).append(' ').append(f(x - k)).append(' ').append(f(cy - r)).append(' ').append(f(x)).append(' ').append(f(cy - r)).append(" c ")
                .append(f(x + k)).append(' ').append(f(cy - r)).append(' ').append(f(x + r)).append(' ').append(f(cy - k)).append(' ').append(f(x + r)).append(' ').append(f(cy)).append(" c f\n");
        return this;
    }

    /** Text with its baseline at {@code y}. */
    public SimplePdf text(float x, float y, String value, float size, boolean bold, int rgb) {
        page.append("BT ").append(color(rgb, false)).append(bold ? "/F2 " : "/F1 ").append(f(size)).append(" Tf ").append(f(x)).append(' ')
                .append(f(HEIGHT - y)).append(" Td (").append(escape(value)).append(") Tj ET\n");
        return this;
    }

    /** Right-aligned text ending at {@code right}. */
    public SimplePdf textRight(float right, float y, String value, float size, boolean bold, int rgb) {
        return text(right - width(value, size, bold), y, value, size, bold, rgb);
    }

    /** Text cut with an ellipsis to fit {@code max} points. */
    public static String fit(String value, float max, float size, boolean bold) {
        String text = value == null ? "" : value;
        if (width(text, size, bold) <= max) return text;
        while (!text.isEmpty() && width(text + "...", size, bold) > max) text = text.substring(0, text.length() - 1);
        return text.isEmpty() ? "" : text.stripTrailing() + "...";
    }

    public static float width(String value, float size, boolean bold) {
        if (value == null) return 0;
        int[] widths = bold ? BOLD : REGULAR;
        long total = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            total += c >= 32 && c <= 126 ? widths[c - 32] : 556;
        }
        return total * size / 1000f;
    }

    public void write(OutputStream out) throws IOException {
        var offsets = new ArrayList<Integer>();
        var body = new ByteArrayOutputStream();
        int pageCount = pages.size();
        // Objects: 1 catalog, 2 pages, 3 Helvetica, 4 Helvetica-Bold, then a page and a content stream per page.
        body.write("%PDF-1.4\n%âãÏÓ\n".getBytes(StandardCharsets.ISO_8859_1));
        offsets.add(body.size());
        body.write("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n".getBytes(StandardCharsets.US_ASCII));
        offsets.add(body.size());
        var kids = new StringBuilder();
        for (int i = 0; i < pageCount; i++) kids.append(5 + i * 2).append(" 0 R ");
        body.write(("2 0 obj\n<< /Type /Pages /Kids [" + kids + "] /Count " + pageCount + " >>\nendobj\n").getBytes(StandardCharsets.US_ASCII));
        offsets.add(body.size());
        body.write("3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n".getBytes(StandardCharsets.US_ASCII));
        offsets.add(body.size());
        body.write("4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\nendobj\n".getBytes(StandardCharsets.US_ASCII));
        for (int i = 0; i < pageCount; i++) {
            int pageId = 5 + i * 2, contentId = pageId + 1;
            offsets.add(body.size());
            body.write((pageId + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + f(WIDTH) + " " + f(HEIGHT) + "]"
                    + " /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents " + contentId + " 0 R >>\nendobj\n").getBytes(StandardCharsets.US_ASCII));
            byte[] content = deflate(pages.get(i).toString().getBytes(WIN_ANSI));
            offsets.add(body.size());
            body.write((contentId + " 0 obj\n<< /Length " + content.length + " /Filter /FlateDecode >>\nstream\n").getBytes(StandardCharsets.US_ASCII));
            body.write(content);
            body.write("\nendstream\nendobj\n".getBytes(StandardCharsets.US_ASCII));
        }
        int xref = body.size();
        var table = new StringBuilder("xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n");
        for (int offset : offsets) table.append(String.format(Locale.ROOT, "%010d 00000 n \n", offset));
        table.append("trailer\n<< /Size ").append(offsets.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        body.write(table.toString().getBytes(StandardCharsets.US_ASCII));
        body.writeTo(out);
    }

    private static byte[] deflate(byte[] input) {
        var deflater = new Deflater(Deflater.BEST_COMPRESSION);
        deflater.setInput(input);
        deflater.finish();
        var out = new ByteArrayOutputStream(Math.max(64, input.length / 3));
        byte[] buffer = new byte[8192];
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer));
        deflater.end();
        return out.toByteArray();
    }

    /** PDF string literal content: WinAnsi characters only, with the delimiters escaped. */
    static String escape(String value) {
        if (value == null) return "";
        var encoder = WIN_ANSI.newEncoder();
        var out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '(' || c == ')' || c == '\\') out.append('\\').append(c);
            else if (c < 32) out.append(' ');
            else if (c < 127 || encoder.canEncode(c)) out.append(c);
            else out.append('?');
        }
        return out.toString();
    }

    private static String color(int rgb, boolean stroke) {
        return f(((rgb >> 16) & 255) / 255f) + " " + f(((rgb >> 8) & 255) / 255f) + " " + f((rgb & 255) / 255f) + (stroke ? " RG " : " rg ");
    }

    private static String f(float value) {
        if (Math.abs(value - Math.round(value)) < 0.001f) return Integer.toString(Math.round(value));
        return String.format(Locale.ROOT, "%.2f", value);
    }

    /** Helvetica advance widths (1/1000 em) for ASCII 32 to 126, from the standard font metrics. */
    private static final int[] REGULAR = {
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};
    private static final int[] BOLD = {
        278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
        975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
        333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
        611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584};
}
