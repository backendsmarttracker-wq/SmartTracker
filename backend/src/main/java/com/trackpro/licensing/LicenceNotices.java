package com.trackpro.licensing;

import com.trackpro.alert.AlertSeverity;
import com.trackpro.alert.AlertType;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertService;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Licence expiry notices, raised as account alerts (bell, alert rules, email recipients on the rule):
 * 30, 14, 7 and 1 days before expiry, and once when the grace period starts. Each tier is sent once per expiry
 * date, so a renewal (which moves the expiry) re-arms them. Accounts with automatic renewal on are only told when
 * the seat actually lapses or when renewal cannot find a seat.
 */
@Service
public class LicenceNotices {
    private static final Logger log = LoggerFactory.getLogger(LicenceNotices.class);
    static final List<String> TIERS = List.of("30d", "14d", "7d", "1d", "grace");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);
    private final NamedParameterJdbcTemplate jdbc;
    private final AlertService alerts;

    public LicenceNotices(NamedParameterJdbcTemplate jdbc, AlertService alerts) { this.jdbc = jdbc; this.alerts = alerts; }

    static String tier(Instant expiry, Instant now) {
        long seconds = Duration.between(now, expiry).getSeconds();
        if (seconds <= 0) return "grace";
        if (seconds <= 86400) return "1d";
        if (seconds <= 7 * 86400) return "7d";
        if (seconds <= 14 * 86400) return "14d";
        if (seconds <= 30 * 86400) return "30d";
        return null;
    }

    @Scheduled(initialDelayString = "${trackpro.licence-notices.initial-delay-ms:120000}", fixedDelayString = "${trackpro.licence-notices.interval-ms:3600000}")
    public void scan() {
        Instant now = Instant.now();
        var rows = jdbc.queryForList("""
            SELECT s.id,s.device_id,s.expires_at,s.expiry_notice_tier,s.expiry_notice_for,d.imei,coalesce(nullif(d.vehicle_plate,''),d.name) AS vehicle,
                   coalesce(policy.auto_renew,false) AS auto_renew
              FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id JOIN devices d ON d.id=s.device_id
              JOIN organisations o ON o.id=p.organisation_id LEFT JOIN licence_policies policy ON policy.organisation_id=p.organisation_id
             WHERE p.revoked=false AND d.archived_at IS NULL AND lower(o.status) IN OPERATIONAL
               AND s.expires_at<=CAST(:soon AS TIMESTAMP WITH TIME ZONE) AND ACCESS_UNTIL>CAST(:now AS TIMESTAMP WITH TIME ZONE)
             ORDER BY s.expires_at,s.id LIMIT 500
            """.replace("ACCESS_UNTIL", LicenceExpirySql.ACCESS_UNTIL).replace("OPERATIONAL", com.trackpro.security.AccountStatus.OPERATIONAL_SQL),
            new MapSqlParameterSource("now", LicenceTime.bind(now)).addValue("soon", LicenceTime.bind(now.plus(Duration.ofDays(30)))));
        for (var row : rows) {
            try {
                Instant expiry = LicenceTime.read(row.get("expires_at"));
                String tier = tier(expiry, now);
                if (tier == null || (Boolean.TRUE.equals(row.get("auto_renew")) && !"grace".equals(tier))) continue;
                Instant noticedFor = LicenceTime.read(row.get("expiry_notice_for"));
                String sent = Objects.equals(noticedFor, expiry) ? (String) row.get("expiry_notice_tier") : null;
                if (sent != null && TIERS.indexOf(sent) >= TIERS.indexOf(tier)) continue;
                int claimed = jdbc.update("UPDATE licence_slots SET expiry_notice_tier=:tier,expiry_notice_for=:expiry WHERE id=:id AND expires_at=:expiry",
                    new MapSqlParameterSource("tier", tier).addValue("expiry", LicenceTime.bind(expiry)).addValue("id", row.get("id")));
                if (claimed == 0) continue;
                String vehicle = String.valueOf(row.get("vehicle"));
                String message = "grace".equals(tier)
                    ? "Licence for " + vehicle + " expired on " + DAY.format(expiry) + ". Tracking continues during the grace period only; renew it in Settings › Licences."
                    : "Licence for " + vehicle + " expires on " + DAY.format(expiry) + ". Renew it in Settings › Licences to keep tracking without interruption.";
                fire((UUID) row.get("device_id"), (String) row.get("imei"), AlertType.LICENCE_EXPIRY,
                    "grace".equals(tier) || "1d".equals(tier) ? AlertSeverity.HIGH : AlertSeverity.MEDIUM, message, now);
            } catch (RuntimeException failure) {
                log.warn("Licence expiry notice failed ({})", failure.getClass().getSimpleName());
            }
        }
    }

    /** Called when automatic renewal declined a due seat: tells the account once per expiry when no same-plan seat is free. */
    public void renewalNotPossible(UUID slotId, UUID deviceId, Instant expiry) {
        var rows = jdbc.queryForList("""
            SELECT d.imei,coalesce(nullif(d.vehicle_plate,''),d.name) AS vehicle,p.plan,p.organisation_id,s.renewal_failure_notice_for
              FROM licence_slots s JOIN licence_packs p ON p.id=s.pack_id JOIN devices d ON d.id=s.device_id WHERE s.id=:id AND s.device_id=:device
            """, Map.of("id", slotId, "device", deviceId));
        if (rows.isEmpty()) return;
        var row = rows.get(0);
        if (Objects.equals(LicenceTime.read(row.get("renewal_failure_notice_for")), expiry)) return;
        boolean stock = Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM licence_packs p JOIN licence_slots s ON s.pack_id=p.id WHERE p.organisation_id=:owner AND p.plan=:plan
              AND p.revoked=false AND s.device_id IS NULL AND s.remaining_seconds=p.duration_seconds AND s.remaining_seconds>0)
            """, Map.of("owner", row.get("organisation_id"), "plan", row.get("plan")), Boolean.class));
        if (stock) return;
        int claimed = jdbc.update("UPDATE licence_slots SET renewal_failure_notice_for=:expiry WHERE id=:id AND expires_at=:expiry",
            new MapSqlParameterSource("expiry", LicenceTime.bind(expiry)).addValue("id", slotId));
        if (claimed == 0) return;
        String plan = LicencePlan.parse(String.valueOf(row.get("plan"))).label();
        fire(deviceId, (String) row.get("imei"), AlertType.LICENCE_RENEWAL_FAILED, AlertSeverity.HIGH,
            "Automatic renewal for " + row.get("vehicle") + " could not run: no spare " + plan + " seat. Add or delegate a seat before " + DAY.format(expiry) + ".",
            Instant.now());
    }

    private void fire(UUID deviceId, String imei, AlertType type, AlertSeverity severity, String message, Instant at) {
        alerts.fire(AlertEvent.builder().deviceId(deviceId).imei(imei).alertType(type).severity(severity).message(message).alertTime(at).build());
    }
}
