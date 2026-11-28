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
  @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.video.RecorderClock recorderClock;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.video.VideoEventOperations videoEvents;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private com.trackpro.video.VideoNativeEventReceipts nativeReceipts;
  @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.beans.factory.ObjectProvider<com.trackpro.video.VideoPanicEvidence> panicEvidence;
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
    if(source.equals("jt808")&&report.kind().equals("PERIPHERAL_DATA")){data.put("payloadBytes",String.valueOf(data.get("dataHex")).length()/2);data.put("dataHex","[masked]");}
    if (data.get("imageBytes") instanceof byte[] image) {
      data.remove("imageBytes");
      if (image.length > 0)
        try {
          data.put("image",identity==null?files.store(deviceId,image,"driver-comparison.jpg",0):files.storeBound(deviceId,image,"driver-comparison.jpg",0,identity.organisation(),identity.boundary()));
        } catch (java.io.IOException e) {
          throw new IllegalStateException("Could not store driver image", e);
        }
    }
    if (report.kind().equals("LOCATION")) ingest(deviceId, data,source,true);
    else if (report.kind().equals("LOCATION_BATCH"))
      for (Object position : (List<?>) data.get("positions")) ingest(deviceId, cast(position),source,false);
    // Telemetry is ingested above; the camera event timeline stores replies and discrete events.
    if (!Set.of("HEARTBEAT", "LOCATION", "LOCATION_BATCH").contains(report.kind()))
      saveEvent(deviceId, report.kind(), data, message.id(), message.sequence(),source);
    commands.response(deviceId, new MettaReports.Report(report.kind(), data));
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> cast(Object v) {
    return (Map<String, Object>) v;
  }

  private void ingest(UUID deviceId, Map<String, Object> p,String source,boolean learnClock) {
    DeviceEntity d = devices.findById(deviceId).orElseThrow();
    Instant time =
        p.get("time") instanceof String s && !s.isBlank()
            ? LocalDateTime.parse(s).atZone(deviceZone).toInstant()
            : Instant.now();
    if(source.equals("jt808")&&recorderClock!=null)time=recorderClock.read(deviceId,p.get("time") instanceof String s?s:null,learnClock).corrected();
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
    boolean historical=source.equals("jt808")&&(!learnClock||time.isBefore(Instant.now().minusSeconds(900))||time.isAfter(Instant.now().plusSeconds(120)));
    long flags = ((Number) p.get("alarmFlags")).longValue();
    Long before = historical?Long.valueOf(0):activeFlags.put(deviceId, flags);
    if(!historical)onRollback(()->activeFlags.compute(deviceId,(ignored,current)->Objects.equals(current,flags)?before:current));
    long changed = flags & ~(before == null ? 0 : before);
    @SuppressWarnings("unchecked")
    var names = (List<String>) p.get("alarms");
    for (String name : names) {
      int bit = flagBit(name);
      if (bit < 0
          || (changed & (1L << bit)) == 0
          || name.equals("POWER_CUT")
          || name.startsWith("RESERVED")) continue;
      if(source.equals("jt808")&&nativeReceipts!=null&&nativeReceipts.existing(deviceId,name,p)!=null)continue;
      AlertType type;
      try {
        type = AlertType.valueOf(name);
      } catch (IllegalArgumentException ignored) {
        type = AlertType.DASHCAM_ALERT;
      }
      if(!historical)alerts.fire(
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
      UUID savedEvent=saveEvent(deviceId, name, p, 0x0200, 0,source);
      if(source.equals("jt808")&&name.equals("SOS")&&savedEvent!=null&&panicEvidence!=null&&panicEvidence.getIfAvailable()!=null){events.flush();panicEvidence.getObject().admit(recorderIdentities.transport(deviceId),savedEvent,time,historical);}
    }
    for (Object item : (List<?>) p.getOrDefault("extendedAlerts", List.of())) {
      Map<String, Object> a = cast(item);
      int state = a.get("state") instanceof Number n ? n.intValue() : 0;
      Instant alarmTime=source.equals("jt808")&&recorderClock!=null?recorderClock.read(deviceId,a.get("time") instanceof String raw?raw:null,false).corrected():time;
      boolean alarmHistorical=historical||source.equals("jt808")&&(alarmTime.isBefore(Instant.now().minusSeconds(900))||alarmTime.isAfter(Instant.now().plusSeconds(120)));
      String type = String.valueOf(a.getOrDefault("type", "CAMERA_ALERT"));
      if(source.equals("jt808")&&a.get("typeCode") instanceof Number code)type=com.trackpro.video.VideoEventTypes.protocol(String.valueOf(a.get("group")),code.intValue(),recorderClock==null?"STANDARD":recorderClock.profile(deviceId));
      if(source.equals("jt808")&&"ADAS".equals(a.get("group"))&&Set.of("FORWARD_COLLISION","TAILGATING").contains(type)&&a.get("detailHex") instanceof String details&&details.length()==10&&Set.of("01","02").contains(details.substring(4,6))){a.put("reclassifiedFrom",type);a.put("departure",details.substring(4,6).equals("01")?"LEFT":"RIGHT");type="LANE_DEPARTURE";}
      String eventKey =
          deviceId
              + ":"
              + a.getOrDefault("group", type)
              + ":"
              + a.getOrDefault("id", type)
              + ":"
              + state;
      if(source.equals("jt808")&&nativeReceipts!=null){if(nativeReceipts.existing(deviceId,state==2?type+"_END":type,a)!=null)continue;}else{Instant observed=Instant.now();Instant recent = seen.put(eventKey, observed);
      if (recent != null && recent.isAfter(Instant.now().minusSeconds(300))) continue;
      onRollback(()->seen.remove(eventKey,observed));}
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
      AlertType generic = source.equals("jt808")?com.trackpro.video.VideoEventTypes.of(type).alert():
          switch (type) {
            case "HARSH_ACCEL" -> AlertType.HARSH_ACCEL;
            case "HARSH_BRAKE" -> AlertType.HARSH_BRAKE;
            case "HARSH_CORNERING" -> AlertType.HARSH_CORNERING;
            default -> AlertType.DASHCAM_ALERT;
          };
      if(source.equals("jt808")&&!com.trackpro.video.VideoEventTypes.of(type).actionable())continue;
      if(!alarmHistorical)alerts.fire(
          AlertEvent.builder()
              .deviceId(deviceId)
              .imei(d.getImei())
              .orgId(d.getOrganisation() == null ? null : d.getOrganisation().getId())
              .alertType(generic)
              .severity(com.trackpro.video.VideoEventTypes.of(type).severity())
              .message(type.replace('_', ' '))
              .alertTime(alarmTime)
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
    var classification=com.trackpro.video.VideoEventTypes.of(kind);
    com.trackpro.video.RecorderClock.Reading clock=new com.trackpro.video.RecorderClock.Reading(null,Instant.now(),"UNKNOWN");
    if(source.equals("jt808")&&recorderClock!=null)clock=recorderClock.read(deviceId,data.get("time") instanceof String s?s:null,false);
    else if(data.get("time") instanceof String time&&!time.isBlank())try{var raw=LocalDateTime.parse(time).atZone(deviceZone).toInstant();clock=new com.trackpro.video.RecorderClock.Reading(raw,raw,"SOURCE");}catch(java.time.DateTimeException invalid){}
    event.setEventTime(clock.corrected());
    event.setEventType(source.equals("jt808")?classification.type():kind.length()>64?kind.substring(0,64):kind);
    event.setSeverity(messageId==0x0200?classification.severity().name():"INFO");event.setLatitude(number(data,"latitude"));event.setLongitude(number(data,"longitude"));event.setSpeedKph(number(data,"speed"));
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("protocol", source.equals("jt808")?"JT808":"MettaX 1.9.0.1");
    metadata.put("messageId", String.format("0x%04X", messageId));
    metadata.put("sequence", sequence);
    metadata.put("data", data);
    metadata.put("category",classification.category());metadata.put("clockState",clock.state());metadata.put("rawTime",clock.raw()==null?null:clock.raw().toString());
    event.setMetadata(json.valueToTree(metadata).toString());
    var saved=events.save(event);UUID id=saved==null?event.getId():saved.getId();
    if(id!=null&&videoEvents!=null){events.flush();var device=devices.findById(deviceId).orElseThrow();videoEvents.record(id,deviceId,device.getOrganisation()==null?null:device.getOrganisation().getId(),clock);}if(id!=null&&source.equals("jt808")&&messageId==0x0200&&nativeReceipts!=null){events.flush();nativeReceipts.remember(deviceId,kind,data,id);}return id;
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
