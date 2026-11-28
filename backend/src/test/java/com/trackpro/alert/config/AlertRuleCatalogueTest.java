package com.trackpro.alert.config;

import static org.junit.jupiter.api.Assertions.*;

import com.trackpro.alert.AlertType;
import com.trackpro.alert.service.AlertPreferenceKey;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The SQL seed for existing accounts and the code seed for new accounts must agree. */
class AlertRuleCatalogueTest {
    @Test void migrationSeedMatchesTheCatalogue() throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/db/migration/V75__alert_rules.sql"))
                + Files.readString(Path.of("src/main/resources/db/migration/V79__fuel_history_reconciliation.sql"))
                + Files.readString(Path.of("src/main/resources/db/migration/V88__licence_expiry_notices.sql"))
                + Files.readString(Path.of("src/main/resources/db/migration/V93__video_event_operations.sql"));
        var row = Pattern.compile("[(]'([^']+)', '([A-Z_]+)', (true|false), '([^']*)'[)]").matcher(sql);
        var seeded = new LinkedHashMap<String, Boolean>();
        while (row.find()) {
            var info = AlertRuleCatalogue.of(AlertType.valueOf(row.group(2)));
            assertEquals(info.label(), row.group(1), row.group(2));
            seeded.put(row.group(2), Boolean.parseBoolean(row.group(3)));
        }
        assertEquals(AlertType.values().length, seeded.size());
        for (var info : AlertRuleCatalogue.all()) assertEquals(info.enabledByDefault(), seeded.get(info.type().name()), info.type().name());
    }

    @Test void emailableTypesHavePreferenceKeys() {
        for (var type : List.of(AlertType.DEVICE_OFFLINE, AlertType.LOW_GPS_SIGNAL, AlertType.POI_ENTER, AlertType.POI_EXIT,
                AlertType.DEVICE_TAMPER, AlertType.TOWING, AlertType.GPS_JAMMING, AlertType.POWER_RESTORED))
            assertNotNull(AlertPreferenceKey.of(type), type.name());
    }
}
