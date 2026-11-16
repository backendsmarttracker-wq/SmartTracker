package com.trackpro.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** The PostgreSQL latest-row join must keep the same filters and ordering as the portable scalar form. */
class DashboardLatestJoinTest {
    @Test void scalarLatestJoinBecomesALateralIndexProbeWithIdenticalPredicates(){
        String scalar="FROM vehicles v LEFT JOIN telemetry_events t ON t.id=(SELECT e.id FROM telemetry_events e\n"
                +" WHERE e.device_id=v.id AND (v.data_visible_from IS NULL OR e.event_time>=v.data_visible_from) ORDER BY e.event_time DESC,e.received_at DESC,e.id DESC FETCH FIRST 1 ROW ONLY)\n WHERE 1=1";
        String lateral=DashboardSnapshotService.lateral(scalar,"telemetry_events","t","e","e.id,e.received_at");
        assertEquals("FROM vehicles v LEFT JOIN LATERAL (SELECT e.id,e.received_at FROM telemetry_events e\n"
                +" WHERE e.device_id=v.id AND (v.data_visible_from IS NULL OR e.event_time>=v.data_visible_from) ORDER BY e.event_time DESC,e.received_at DESC,e.id DESC FETCH FIRST 1 ROW ONLY) t ON TRUE\n WHERE 1=1",lateral);
    }
    @Test void anUnexpectedQueryShapeFailsLoudlyInsteadOfSilentlyFallingBack(){
        assertThrows(IllegalStateException.class,()->DashboardSnapshotService.lateral("SELECT 1","telemetry_events","t","e","e.id"));
    }
}
