package com.trackpro;

import static org.assertj.core.api.Assertions.assertThat;

import com.trackpro.model.DeviceEntity;
import com.trackpro.model.TelemetryEvent;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.TelemetryEventRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest(
    properties = {
      "spring.flyway.enabled=false",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.trackpro.LatestTelemetryLookupTest$SqlCapture"
    })
@ActiveProfiles("test")
class LatestTelemetryLookupTest {
  @Autowired DeviceRepository devices;
  @Autowired TelemetryEventRepository telemetry;

  public static class SqlCapture implements StatementInspector {
    static final ThreadLocal<List<String>> queries = ThreadLocal.withInitial(ArrayList::new);

    public String inspect(String sql) {
      queries.get().add(sql);
      return sql;
    }
  }

  DeviceEntity device(String imei) {
    var d = new DeviceEntity();
    d.setImei(imei);
    d.setName(imei);
    return devices.saveAndFlush(d);
  }

  TelemetryEvent point(DeviceEntity d, int received, int event, boolean gps) {
    var p = new TelemetryEvent();
    p.setDevice(d);
    p.setReceivedAt(Instant.parse("2026-11-09T00:00:00Z").plusSeconds(received));
    p.setEventTime(Instant.parse("2026-11-09T00:00:00Z").plusSeconds(event));
    if (gps) {
      p.setLatitude(6.0);
      p.setLongitude(3.0);
    }
    return telemetry.saveAndFlush(p);
  }

  @Test
  void latestUsesDeviceTimeAndOneBatchQueryInsteadOfPromotingLateOldSamples() {
    var a = device("000000000009901");
    var b = device("000000000009902");
    var latest = point(a, 1, 100, true);
    point(a, 2, 1, false);
    var other = point(b, 3, 1, true);
    SqlCapture.queries.get().clear();
    var rows = telemetry.findLatestReportsForDevices(List.of(a.getId(), b.getId(), a.getId()));
    assertThat(rows)
        .extracting(TelemetryEvent::getId)
        .containsExactly(latest.getId(), other.getId());
    var queries = SqlCapture.queries.get().stream().map(String::toLowerCase).filter(s -> s.stripLeading().startsWith("select ")).toList();
    assertThat(queries)
        .hasSize(1)
        .allSatisfy(
            sql -> {
              assertThat(sql).doesNotContain("max(").contains("limit 1");
            });
  }

  @Test
  void lastPositionSkipsNewerStatusOnlyReportsAndDevicesWithoutGps() {
    var a = device("000000000009903");
    var b = device("000000000009904");
    var position = point(a, 1, 1, true);
    point(a, 2, 2, false);
    point(b, 2, 2, false);
    assertThat(telemetry.findLatestForDevices(List.of(a.getId(), b.getId())))
        .extracting(TelemetryEvent::getId)
        .containsExactly(position.getId());
    assertThat(telemetry.findLatestForDevices(List.of())).isEmpty();
  }

  @Test
  void tiedTimestampsReturnOneStableRecord() {
    var a = device("000000000009905");
    point(a, 1, 1, true);
    point(a, 1, 1, true);
    var first = telemetry.findLatestReportsForDevices(List.of(a.getId()));
    assertThat(first).hasSize(1);
    assertThat(telemetry.findLatestReportsForDevices(List.of(a.getId())))
        .extracting(TelemetryEvent::getId)
        .containsExactly(first.get(0).getId());
  }
}
