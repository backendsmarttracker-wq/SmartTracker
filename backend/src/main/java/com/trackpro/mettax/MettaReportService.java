package com.trackpro.mettax;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trackpro.alert.*;
import com.trackpro.alert.dto.AlertEvent;
import com.trackpro.alert.service.AlertService;
import com.trackpro.model.*;
import com.trackpro.repository.*;
import com.trackpro.service.DashcamIdentity;
import com.trackpro.telemetry.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MettaReportService {
  private final DeviceRepository devices;
  private final DashcamEventRepository events;
  private final TelemetryService telemetry;
  private final ObjectMapper json;
  private final MettaCommandService commands;
  private final AlertService alerts;
  private final MettaFiles files;
  private final ZoneId deviceZone;
  @org.springframework.beans.factory.annotation.Autowired private org.springframework.context.ApplicationEventPublisher applicationEvents;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.jdbc.core.JdbcTemplate recorderDirectory;
  @org.springframework.beans.factory.annotation.Autowired private com.trackpro.video.VideoEvidenceRequests evidenceRequests;
  @org.springframework.beans.factory.annotation.Autowired private com.trackpro.video.RecorderIdentityService recorderIdentities;
  private final java.util.concurrent.ConcurrentMap<UUID, Long> activeFlags =
      new java.util.concurrent.ConcurrentHashMap<>();
  private final java.util.concurrent.ConcurrentMap<String, Instant> seen =
      new java.util.concurrent.ConcurrentHashMap<>();

  public MettaReportService(
      DeviceRepository devices,
      DashcamEventRepository events,
      TelemetryService telemetry,
      ObjectMapper json,
      MettaCommandService commands,
      AlertService alerts,
      MettaFiles files,
      @Value("${trackpro.mettax.device-timezone:Africa/Lagos}") String timezone) {
    this.devices = devices;
    this.events = events;
    this.telemetry = telemetry;
    this.json = json;
    this.commands = commands;
    this.alerts = alerts;
    this.files = files;
    this.deviceZone = ZoneId.of(timezone);
  }

  public UUID resolve(String terminal) {
    String canonical = terminal.replaceFirst("^0+(?!$)", "");
    var candidates =
        devices.findByDeviceTypeIgnoreCase("Dashcam").stream()
            .filter(
                d -> {
                  try {
                    return DashcamIdentity.providerUniqueId(d)
                        .replaceFirst("^0+(?!$)", "")
                        .equals(canonical);
                  } catch (IllegalArgumentException ignored) {
                    return false;
                  }
                })
            .map(DeviceEntity::getId)
            .toList();
    if (candidates.size() != 1)
      throw new IllegalArgumentException(
          candidates.isEmpty()
              ? "Unknown camera terminal"
              : "Camera terminal is assigned to more than one device");
    UUID device=candidates.get(0);
    if(recorderDirectory!=null&&recorderDirectory.queryForObject("SELECT count(*) FROM video_recorders WHERE device_id=?",Integer.class,device)>0)
      throw new IllegalArgumentException("Commissioned recorder must use the native control and attachment endpoints");
    return device;
  }

  @Transactional
  public void accept(UUID deviceId, MettaCodec.Message message) {
    accept(deviceId,message,"mettax");
  }

  @Transactional
  public void accept(UUID deviceId, MettaCodec.Message message,String source) {
    accept(deviceId,message,source,null);
  }

  @Transactional
  public void accept(UUID deviceId,MettaCodec.Message message,String source,com.trackpro.video.RecorderIdentityService.Identity identity){
    if("jt808".equals(source)){
      if(identity==null||!identity.device().equals(deviceId))throw new IllegalArgumentException("Native report requires its authenticated session");
      recorderDirectory.queryForList("SELECT id FROM devices WHERE id=? FOR UPDATE",deviceId);recorderIdentities.validate(identity);
    }
    var report = MettaReports.decode(message.id(), message.body());
    Map<String, Object> data = new LinkedHashMap<>(report.data());
    if (data.get("imageBytes") instanceof byte[] image) {
      data.remove("imageBytes");
      if (image.length > 0)
        try {
          data.put("image",identity==null?files.store(deviceId,image,"driver-comparison.jpg",0):files.storeBound(deviceId,image,"driver-comparison.jpg",0,identity.organisation(),identity.boundary()));
        } catch (java.io.IOException e) {
          throw new IllegalStateException("Could not store driver image", e);
        }
    }
    if (report.kind().equals("LOCATION")) ingest(deviceId, data,source);
    else if (report.kind().equals("LOCATION_BATCH"))
      for (Object position : (List<?>) data.get("positions")) ingest(deviceId, cast(position),source);
    // Telemetry is ingested above; the camera event timeline stores replies and discrete events.
    if (!Set.of("HEARTBEAT", "LOCATION", "LOCATION_BATCH").contains(report.kind()))
      saveEvent(deviceId, report.kind(), data, message.id(), message.sequence(),source);
    commands.response(deviceId, new MettaReports.Report(report.kind(), data));
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> cast(Object v) {
    return (Map<String, Object>) v;
  }

  private void ingest(UUID deviceId, Map<String, Object> p,String source) {
    DeviceEntity d = devices.findById(deviceId).orElseThrow();
    Instant time =
        p.get("time") instanceof String s && !s.isBlank()
            ? LocalDateTime.parse(s).atZone(deviceZone).toInstant()
            : Instant.now();
    telemetry.ingestTelemetry(
        DeviceFrame.builder()
            .imei(d.getImei())
            .eventTime(time)
            .latitude(number(p, "latitude"))
            .longitude(number(p, "longitude"))
            .altitudeM(number(p, "altitude"))
            .speedKph(number(p, "speed"))
            .headingDeg(number(p, "heading"))
            .ignition((Boolean) p.get("ignition"))
            .gpsFix((Boolean) p.get("gpsFix"))
            .powerCut((Boolean) p.get("powerCut"))
            .satellites(integer(p, "satellites"))
            .gsmSignal(integer(p, "gsm"))
            .odometerM(p.get("odometerM") instanceof Number n ? n.longValue() : null)
            .rawPayload(
                json.createObjectNode()
                    .put("source", source)
                    .put("deviceTimeKnown",p.get("time") instanceof String reportedTime && !reportedTime.isBlank())
                    .put("alarmFlags", ((Number) p.get("alarmFlags")).longValue())
                    .put("statusFlags", ((Number) p.get("statusFlags")).longValue())
                    .toString())
            .build());
    long flags = ((Number) p.get("alarmFlags")).longValue();
    Long before = activeFlags.put(deviceId, flags);
    onRollback(()->activeFlags.compute(deviceId,(ignored,current)->Objects.equals(current,flags)?before:current));
    long changed = flags & ~(before == null ? 0 : before);
    @SuppressWarnings("unchecked")
    var names = (List<String>) p.get("alarms");
    for (String name : names) {
      int bit = flagBit(name);
      if (bit < 0
          || (changed & (1L << bit)) == 0
          || name.equals("POWER_CUT")
          || name.startsWith("RESERVED")) continue;
      AlertType type;
      try {
        type = AlertType.valueOf(name);
      } catch (IllegalArgumentException ignored) {
        type = AlertType.DASHCAM_ALERT;
      }
      alerts.fire(
          AlertEvent.builder()
              .deviceId(deviceId)
              .imei(d.getImei())
              .orgId(d.getOrganisation() == null ? null : d.getOrganisation().getId())
              .alertType(type)
              .severity(
                  name.equals("SOS") || name.equals("CRASH") || name.equals("ROLLOVER")
                      ? AlertSeverity.CRITICAL
                      : AlertSeverity.HIGH)
              .message(name.replace('_', ' '))
              .alertTime(time)
              .latitude(number(p, "latitude"))
              .longitude(number(p, "longitude"))
              .speedKph(number(p, "speed"))
              .build());
      saveEvent(deviceId, name, p, 0x0200, 0,source);
    }
    for (Object item : (List<?>) p.getOrDefault("extendedAlerts", List.of())) {
      Map<String, Object> a = cast(item);
      int state = a.get("state") instanceof Number n ? n.intValue() : 0;
      String type = String.valueOf(a.getOrDefault("type", "CAMERA_ALERT"));
      String eventKey =
          deviceId
              + ":"
              + a.getOrDefault("group", type)
              + ":"
              + a.getOrDefault("id", type)
              + ":"
              + state;
      Instant observed=Instant.now();Instant recent = seen.put(eventKey, observed);
      if (recent != null && recent.isAfter(Instant.now().minusSeconds(300))) continue;
      onRollback(()->seen.remove(eventKey,observed));
      UUID eventId=saveEvent(deviceId, state == 2 ? type + "_END" : type, a, 0x0200, 0,source);
      if (state != 2
          && a.get("identifierHex") instanceof String identifier
          && identifier.length() == 32
          && Integer.parseInt(identifier.substring(28, 30), 16) > 0) {
        try {
          if(source.equals("jt808")){events.flush();UUID request=evidenceRequests.prepare(deviceId,eventId,identifier);applicationEvents.publishEvent(new com.trackpro.video.RecorderAttachmentRequested(deviceId,identifier,request));}
          else commands.requestAttachments(deviceId, identifier);
        } catch (RuntimeException failure) {
          if(source.equals("jt808"))throw failure;
          org.slf4j.LoggerFactory.getLogger(MettaReportService.class)
              .warn("Could not request recorder alert attachments for device {}", deviceId);
        }
      }
      if (state == 2
          || Set.of(
                  "ACTIVE_SNAPSHOT", "AUTOMATIC_SNAPSHOT", "DRIVER_CHANGE", "ROAD_SIGN_RECOGNITION")
              .contains(type)) continue;
      if (type.equals("TPMS_REPORT")
          && a.get("wheels") instanceof List<?> wheels
          && wheels.stream()
              .allMatch(wheel -> ((((Number) cast(wheel).get("flags")).intValue()) & 0xfffe) == 0))
        continue;
      AlertType generic =
          switch (type) {
            case "HARSH_ACCEL" -> AlertType.HARSH_ACCEL;
            case "HARSH_BRAKE" -> AlertType.HARSH_BRAKE;
            case "HARSH_CORNERING" -> AlertType.HARSH_CORNERING;
            default -> AlertType.DASHCAM_ALERT;
          };
      alerts.fire(
          AlertEvent.builder()
              .deviceId(deviceId)
              .imei(d.getImei())
              .orgId(d.getOrganisation() == null ? null : d.getOrganisation().getId())
              .alertType(generic)
              .severity(AlertSeverity.HIGH)
              .message(type.replace('_', ' '))
              .alertTime(time)
              .latitude(number(p, "latitude"))
              .longitude(number(p, "longitude"))
              .speedKph(number(p, "speed"))
              .build());
    }
  }

  public UUID saveEvent(
      UUID deviceId, String kind, Map<String, Object> data, int messageId, int sequence) {
    return saveEvent(deviceId,kind,data,messageId,sequence,"mettax");
  }

  public UUID saveEvent(
      UUID deviceId, String kind, Map<String, Object> data, int messageId, int sequence,String source) {
    DashcamEvent event = new DashcamEvent();
    event.setDevice(devices.getReferenceById(deviceId));
    event.setEventTime(Instant.now());
    event.setEventType(kind.length() > 64 ? kind.substring(0, 64) : kind);
    event.setSeverity("INFO");
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("protocol", source.equals("jt808")?"JT808":"MettaX 1.9.0.1");
    metadata.put("messageId", String.format("0x%04X", messageId));
    metadata.put("sequence", sequence);
    metadata.put("data", data);
    event.setMetadata(json.valueToTree(metadata).toString());
    var saved=events.save(event);return saved==null?event.getId():saved.getId();
  }

  private static int flagBit(String name) {
    String[] names = {
      "SOS",
      "OVERSPEED",
      "FATIGUE",
      "DANGER",
      "GNSS_FAILURE",
      "ANTENNA_CUT",
      "ANTENNA_SHORT",
      "LOW_EXTERNAL_BATTERY",
      "POWER_CUT",
      "DISPLAY_FAILURE",
      "TTS_FAILURE",
      "CAMERA_FAILURE",
      "IC_CARD_FAILURE",
      "OVERSPEED_WARNING",
      "FATIGUE_WARNING",
      "VIBRATION_SHOCK",
      "DEVICE_TAMPER",
      "RESERVED_17",
      "DRIVING_OVERTIME",
      "PARKING_OVERTIME",
      "AREA_TRANSITION",
      "ROUTE_TRANSITION",
      "ROUTE_TIME",
      "ROUTE_DEVIATION",
      "VSS_FAILURE",
      "FUEL_ABNORMAL",
      "VEHICLE_THEFT",
      "IGNITION_ANOMALY",
      "UNEXPECTED_MOVEMENT",
      "CRASH",
      "ROLLOVER",
      "DOOR_OPEN"
    };
    return java.util.Arrays.asList(names).indexOf(name);
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 60000)
  public void expire() {
    seen.entrySet().removeIf(e -> e.getValue().isBefore(Instant.now().minusSeconds(600)));
  }

  private static void onRollback(Runnable action){
    if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){@Override public void afterCompletion(int status){if(status!=STATUS_COMMITTED)action.run();}});
  }

  private static Double number(Map<String, Object> p, String k) {
    return p.get(k) instanceof Number n ? n.doubleValue() : null;
  }

  private static Integer integer(Map<String, Object> p, String k) {
    return p.get(k) instanceof Number n ? n.intValue() : null;
  }
}
