package com.trackpro.reporting;

import com.trackpro.exception.BadRequestException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Validation for scheduled report recipients. Addresses are trimmed, checked, and de-duplicated case-insensitively
 * across To, Cc and Bcc, keeping the first occurrence in that order (an address in To and Cc stays in To only).
 */
public final class RecipientRules {
    public static final int MAX_TOTAL = 50;
    public static final int MAX_LENGTH = 254;
    private static final Pattern ADDRESS = Pattern.compile("^[^\\s@\"<>(),;:\\\\\\[\\]]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*\\.(?:[A-Za-z]{2,63}|xn--[A-Za-z0-9-]{1,59})$");
    public record Recipients(List<String> to, List<String> cc, List<String> bcc) {
        public static final Recipients NONE = new Recipients(List.of(), List.of(), List.of());
        public int total() { return to.size() + cc.size() + bcc.size(); }
        public List<String> all() { var all = new ArrayList<String>(to); all.addAll(cc); all.addAll(bcc); return List.copyOf(all); }
    }
    private RecipientRules() {}

    public static boolean valid(String address) {
        return address != null && address.length() <= MAX_LENGTH && address.chars().noneMatch(Character::isISOControl) && ADDRESS.matcher(address).matches();
    }

    /** Normalises one address for comparison and storage keys. */
    public static String key(String address) { return address.trim().toLowerCase(Locale.ROOT); }

    /**
     * @param requireTo whether at least one To address is required (email delivery)
     */
    public static Recipients normalise(List<String> to, List<String> cc, List<String> bcc, boolean requireTo) {
        var seen = new HashSet<String>();
        var cleanTo = clean(to, "To", seen);
        var cleanCc = clean(cc, "Cc", seen);
        var cleanBcc = clean(bcc, "Bcc", seen);
        var result = new Recipients(cleanTo, cleanCc, cleanBcc);
        if (result.total() > MAX_TOTAL) throw new BadRequestException("Add at most " + MAX_TOTAL + " recipients across To, Cc and Bcc");
        if (requireTo && cleanTo.isEmpty()) throw new BadRequestException("Add at least one To recipient for email delivery");
        return result;
    }

    private static List<String> clean(List<String> values, String field, Set<String> seen) {
        if (values == null) return List.of();
        // Reject oversized payloads before doing any per-address work.
        if (values.size() > MAX_TOTAL * 4) throw new BadRequestException("Add at most " + MAX_TOTAL + " recipients across To, Cc and Bcc");
        var result = new ArrayList<String>();
        for (var value : values) {
            if (value == null || value.isBlank()) continue;
            String address = value.trim();
            if (!valid(address)) throw new BadRequestException("“" + shorten(address) + "” in " + field + " is not a valid email address");
            if (seen.add(key(address))) result.add(address);
        }
        return List.copyOf(result);
    }

    private static String shorten(String value) {
        String visible = value.replaceAll("\\p{Cntrl}", "");
        return visible.length() > 80 ? visible.substring(0, 77) + "…" : visible;
    }
}
