package com.trackpro.mettax;

import static com.trackpro.mettax.MettaCodec.*;

import java.util.*;

/** Lossless report decoding: unknown/custom fields remain available as hex. */
public final class MettaReports {
  public record Report(String kind, Map<String, Object> data) {}

  private static final String[] ALARMS = {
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
  private static final Map<Integer, String> ADAS =
      Map.ofEntries(
          Map.entry(1, "FORWARD_COLLISION"),
          Map.entry(2, "LANE_DEPARTURE"),
          Map.entry(3, "TOO_CLOSE"),
          Map.entry(4, "PEDESTRIAN_COLLISION"),
          Map.entry(5, "FREQUENT_LANE_CHANGE"),
          Map.entry(6, "ROAD_SIGN_EXCEEDANCE"),
          Map.entry(7, "OBSTACLE"),
          Map.entry(16, "ROAD_SIGN_RECOGNITION"),
          Map.entry(17, "ACTIVE_SNAPSHOT"));
  private static final Map<Integer, String> DMS =
      Map.ofEntries(
          Map.entry(1, "FATIGUE"),
          Map.entry(2, "PHONE_CALL"),
          Map.entry(3, "SMOKING"),
          Map.entry(4, "DISTRACTED"),
          Map.entry(5, "DRIVER_NOT_DETECTED"),
          Map.entry(6, "HANDS_OFF_WHEEL"),
          Map.entry(7, "INFRARED_BLOCKING"),
          Map.entry(8, "SEAT_BELT"),
          Map.entry(10, "CAMERA_BLOCKED"),
          Map.entry(13, "PHONE_USE"),
          Map.entry(16, "AUTOMATIC_SNAPSHOT"),
          Map.entry(17, "DRIVER_CHANGE"));
  private static final Map<Integer, String> AGGRESSIVE =
      Map.of(
          1,
          "HARSH_ACCEL",
          2,
          "HARSH_BRAKE",
          3,
          "HARSH_CORNERING",
          4,
          "IDLE_EXCEEDED",
          5,
          "ABNORMAL_ENGINE_SHUTDOWN",
          6,
          "NEUTRAL_COASTING",
          7,
          "ENGINE_OVERSPEED");

  private MettaReports() {}

  public static Report decode(int id, byte[] body) {
    Reader r = new Reader(body);
    Map<String, Object> d = new LinkedHashMap<>();
    String kind;
    switch (id) {
      case 0x0001, 0x1001 -> {
        kind = "COMMAND_RESULT";
        d.put("responseSequence", r.u16());
        d.put("responseMessageId", r.u16());
        d.put("result", r.u8());
      }
      case 0x0200 -> {
        kind = "LOCATION";
        d.putAll(location(body));
        r.bytes(r.remaining());
      }
      case 0x0704 -> {
        kind = "LOCATION_BATCH";
        int n = r.u16();
        if (n < 1 || n > 4096) throw new IllegalArgumentException("Invalid batch count");
        d.put("batchType", r.u8());
        List<Object> positions = new ArrayList<>();
        for (int i = 0; i < n; i++) positions.add(location(r.bytes(r.u16())));
        d.put("positions", positions);
      }
      case 0x0805 -> {
        kind = "CAPTURE_RESULT";
        d.put("responseSequence", r.u16());
        int result = r.u8();
        d.put("result", result);
        if (result == 0) {
          int count = r.u16();
          List<Long> ids = new ArrayList<>();
          for (int i = 0; i < count; i++) ids.add(r.u32());
          d.put("mediaIds", ids);
        }
      }
      case 0x0900 -> {
        kind = "PERIPHERAL_DATA";
        d.put("type", r.u8());
        d.put("dataHex", hex(r.bytes(r.remaining())));
      }
      case 0x1205 -> {
        kind = "RECORDING_LIST";
        d.put("responseSequence", r.u16());
        long n = r.u32();
        if (n > 100000 || r.remaining() != n * 28)
          throw new IllegalArgumentException("Invalid recording list length");
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
          Map<String, Object> v = new LinkedHashMap<>();
          v.put("channel", r.u8());
          v.put("startTime", time(r.bytes(6)));
          v.put("endTime", time(r.bytes(6)));
          v.put("alarmMask", Long.toUnsignedString(r.u64(), 16));
          v.put("mediaType", r.u8());
          v.put("streamType", r.u8());
          v.put("storageType", r.u8());
          v.put("size", r.u32());
          rows.add(v);
        }
        d.put("recordings", rows);
      }
      case 0x1206 -> {
        kind = "UPLOAD_RESULT";
        d.put("responseSequence", r.u16());
        d.put("result", r.u8());
      }
      case 0x1210 -> {
        kind = "ATTACHMENT_LIST";
        d.put("terminalId", r.text(7).replace("\0", ""));
        d.put("identifierHex", hex(r.bytes(16)));
        d.put("alertNumber", r.text(32).replace("\0", ""));
        d.put("informationType", r.u8());
        int n = r.u8();
        List<Object> files = new ArrayList<>();
        for (int i = 0; i < n; i++) files.add(Map.of("name", r.string8(), "size", r.u32()));
        d.put("files", files);
      }
      case 0x1211, 0x1212 -> {
        kind = id == 0x1211 ? "FILE_START" : "FILE_COMPLETE";
        d.put("name", r.string8());
        d.put("fileType", r.u8());
        d.put("size", r.u32());
      }
      case 0x0e10 -> {
        kind = "DRIVER_COMPARISON";
        int result = r.u8();
        d.put("result", result);
        d.put("threshold", r.u8());
        d.put("similarity", r.u16() / 100.0);
        d.put("comparisonType", r.u8());
        d.put("driverId", r.string8());
        d.put("location", location(r.bytes(28)));
        d.put("imageFormat", r.u8());
        byte[] image = r.bytes(r.remaining());
        d.put("imageBytes", image);
        d.put("imageSize", image.length);
      }
      case 0x0100 -> {
        kind = "REGISTRATION";
        d.put("province", r.u16());
        d.put("city", r.u16());
        d.put("manufacturer", r.text(5));
        d.put("model", r.text(20).replace("\0", ""));
        d.put("terminalId", r.text(7).replace("\0", ""));
        d.put("plateColor", r.u8());
        d.put("plate", r.text(r.remaining()));
      }
      case 0x0002 -> kind = "HEARTBEAT";
      default -> {
        kind = "CUSTOM_REPORT";
        d.put("dataHex", hex(r.bytes(r.remaining())));
      }
    }
    if (r.remaining() > 0) d.put("trailingHex", hex(r.bytes(r.remaining())));
    return new Report(kind, d);
  }

  public static Map<String, Object> location(byte[] body) {
    Reader r = new Reader(body);
    Map<String, Object> p = new LinkedHashMap<>();
    long alarm = r.u32(), status = r.u32();
    p.put("alarmFlags", alarm);
    p.put("statusFlags", status);
    p.put("alarms", bits(alarm, ALARMS));
    p.put("ignition", (status & 1) != 0);
    p.put("gpsFix", (status & 2) != 0);
    p.put("powerCut", (alarm & 256) != 0);
    p.put("loadStatus", (status >>> 8) & 3);
    p.put("fuelCircuitDisconnected", (status & (1 << 10)) != 0);
    p.put("electricalCircuitDisconnected", (status & (1 << 11)) != 0);
    p.put("doorsLocked", (status & (1 << 12)) != 0);
    p.put("openDoorMask", (status >>> 13) & 31);
    p.put("gnssSystemsMask", (status >>> 18) & 15);
    double lat = r.u32() / 1_000_000.0, lon = r.u32() / 1_000_000.0;
    if (lat > 90 || lon > 180) throw new IllegalArgumentException("Invalid coordinates");
    p.put("latitude", (status & 4) != 0 ? -lat : lat);
    p.put("longitude", (status & 8) != 0 ? -lon : lon);
    p.put("altitude", r.u16());
    p.put("speed", r.u16() / 10.0);
    p.put("heading", r.u16());
    p.put("time", time(r.bytes(6)));
    List<Object> extras = new ArrayList<>();
    List<Object> alerts = new ArrayList<>();
    while (r.remaining() > 0) {
      if (r.remaining() < 2) {
        p.put("unparsedOptionalHex", hex(r.bytes(r.remaining())));
        break;
      }
      int id = r.u8(), len = r.u8();
      if (len > r.remaining()) {
        p.put(
            "unparsedOptionalHex",
            hex(new Writer().u8(id).u8(len).bytes(r.bytes(r.remaining())).array()));
        break;
      }
      byte[] bytes = r.bytes(len);
      Reader v = new Reader(bytes);
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("id", id);
      item.put("hex", hex(bytes));
      try {
        switch (id) {
          case 1 -> p.put("odometerM", v.u32() * 100L);
          case 2 -> p.put("fuelLiters", v.u16() / 10.0);
          case 3 -> p.put("recorderSpeed", v.u16() / 10.0);
          case 4 -> p.put("alertSequence", v.u16());
          case 0x11 -> {
            int type = v.u8();
            item.put("locationType", type);
            if (type != 0) item.put("areaId", v.u32());
          }
          case 0x12 -> {
            item.put("locationType", v.u8());
            item.put("areaId", v.u32());
            item.put("direction", v.u8());
          }
          case 0x13 -> {
            item.put("sectionId", v.u32());
            item.put("seconds", v.u16());
            item.put("result", v.u8());
          }
          case 0x14, 0x15, 0x16 -> {
            long mask = v.u32();
            item.put("flags", mask);
            if (mask != 0)
              alerts.add(
                  Map.of(
                      "type",
                      id == 0x14
                          ? "VIDEO_ALERT"
                          : id == 0x15 ? "VIDEO_SIGNAL_LOSS" : "VIDEO_OBSTRUCTION",
                      "flags",
                      mask));
          }
          case 0x17 -> {
            int flags = v.u16();
            item.put("flags", flags);
            if (flags != 0)
              alerts.add(
                  Map.of(
                      "type",
                      "STORAGE_FAILURE",
                      "mainStorageMask",
                      flags & 4095,
                      "backupStorageMask",
                      flags >>> 12));
          }
          case 0x18 -> {
            int flags = v.u16();
            item.put("flags", flags);
            if (v.remaining() > 0) item.put("fatigueLevel", v.u8());
            if (flags != 0)
              alerts.add(
                  Map.of(
                      "type",
                      "DRIVING_BEHAVIOR",
                      "behaviors",
                      bits(flags, new String[] {"FATIGUE", "PHONE_CALL", "SMOKING"})));
          }
          case 0x25 -> item.put("signals", v.u32());
          case 0x2a -> item.put("ioFlags", v.u16());
          case 0x2b -> {
            item.put("ad0", v.u16());
            item.put("ad1", v.u16());
          }
          case 0x30 -> p.put("gsm", v.u8());
          case 0x31 -> p.put("satellites", v.u8());
          case 0x64, 0x65, 0x70 -> {
            Map<String, Object> alert = extended(id, bytes);
            item.put("alert", alert);
            alerts.add(alert);
          }
          case 0x67 -> {
            Map<String, Object> alert = new LinkedHashMap<>();
            alert.put("group", "BSM");
            alert.put("id", v.u32());
            alert.put("state", v.u8());
            int type = v.u8();
            alert.put(
                "type",
                switch (type) {
                  case 1 -> "REAR_PROXIMITY";
                  case 2 -> "LEFT_REAR_PROXIMITY";
                  case 3 -> "RIGHT_REAR_PROXIMITY";
                  case 0xe0 -> "FRONT_PROXIMITY";
                  default -> "CUSTOM_" + type;
                });
            alert.put("speed", v.u8());
            alert.put("altitude", v.u16());
            alert.put("latitude", v.u32() / 1e6);
            alert.put("longitude", v.u32() / 1e6);
            alert.put("time", time(v.bytes(6)));
            alert.put("vehicleStatus", v.u16());
            alert.put("identifierHex", hex(v.bytes(16)));
            alerts.add(alert);
            item.put("alert", alert);
          }
          case 0x66 -> {
            item.put("group", "TPMS");
            item.put("id", v.u32());
            item.put("state", v.u8());
            item.put("speed", v.u8());
            item.put("altitude", v.u16());
            item.put("latitude", v.u32() / 1e6);
            item.put("longitude", v.u32() / 1e6);
            item.put("time", time(v.bytes(6)));
            item.put("vehicleStatus", v.u16());
            item.put(
                "identifierHex",
                hex(
                    v.bytes(
                        16))); /* Vendor table overlaps count at offset 39 with identifier. Keep the remaining bytes losslessly pending fixture confirmation. */
            item.put("wheelDataHex", hex(v.bytes(v.remaining())));
            int countOffset = -1;
            for (int candidate : new int[] {40, 39}) {
              if (bytes.length > candidate
                  && (bytes.length - candidate - 1) == (bytes[candidate] & 255) * 10) {
                countOffset = candidate;
                break;
              }
            }
            if (countOffset >= 0) {
              Reader wheels = new Reader(Arrays.copyOfRange(bytes, countOffset + 1, bytes.length));
              List<Object> readings = new ArrayList<>();
              while (wheels.remaining() > 0) {
                int position = wheels.u8();
                int reserved = wheels.u8();
                int flags = wheels.u16();
                readings.add(
                    Map.of(
                        "position",
                        position,
                        "reserved",
                        reserved,
                        "flags",
                        flags,
                        "pressureKpa",
                        wheels.u16(),
                        "temperatureC",
                        (short) wheels.u16(),
                        "batteryPercent",
                        wheels.u16()));
              }
              item.put("wheelLayoutCountOffset", countOffset);
              item.put("wheels", readings);
            }
            var alert = new LinkedHashMap<>(item);
            alert.put("type", "TPMS_REPORT");
            alerts.add(alert);
          }
          default -> {
            /* Reserved and vendor-specific payloads are retained, not guessed. */
          }
        }
      } catch (IllegalArgumentException | java.time.DateTimeException error) {
        item.put(
            "decodeError",
            error.getMessage() == null ? "Unsupported optional data layout" : error.getMessage());
      }
      extras.add(item);
    }
    p.put("extras", extras);
    p.put("extendedAlerts", alerts);
    return p;
  }

  public static Map<String, Object> attachmentTelemetry(byte[] record) {
    if (record.length != 64)
      throw new IllegalArgumentException("Attachment telemetry records must be 64 bytes");
    int checksum = 0;
    for (int i = 0; i < 63; i++) checksum += record[i] & 255;
    if ((checksum & 255) != (record[63] & 255))
      throw new IllegalArgumentException("Attachment telemetry checksum failed");
    Reader r = new Reader(record);
    Map<String, Object> d = new LinkedHashMap<>();
    d.put("totalBlocks", r.u32());
    d.put("block", r.u32());
    d.put("location", location(r.bytes(28)));
    d.put(
        "accelerationG",
        List.of((short) r.u16() / 100.0, (short) r.u16() / 100.0, (short) r.u16() / 100.0));
    d.put(
        "angularVelocity",
        List.of((short) r.u16() / 100.0, (short) r.u16() / 100.0, (short) r.u16() / 100.0));
    d.put("pulseSpeed", r.u16() / 10.0);
    d.put("obdSpeed", r.u16() / 10.0);
    d.put("gear", r.u8());
    d.put("acceleratorPercent", r.u8());
    d.put("brakePedalPercent", r.u8());
    d.put("braking", r.u8() != 0);
    d.put("rpm", r.u16());
    d.put("steeringAngle", (short) r.u16());
    d.put("turnSignal", r.u8());
    d.put("reservedHex", hex(r.bytes(2)));
    r.u8();
    return d;
  }

  private static Map<String, Object> extended(int id, byte[] data) {
    Reader r = new Reader(data);
    Map<String, Object> a = new LinkedHashMap<>();
    a.put("group", id == 0x64 ? "ADAS" : id == 0x65 ? "DMS" : "GSENSOR");
    a.put("id", r.u32());
    a.put("state", r.u8());
    int type = r.u8();
    a.put(
        "type",
        (id == 0x64 ? ADAS : id == 0x65 ? DMS : AGGRESSIVE).getOrDefault(type, "CUSTOM_" + type));
    a.put("typeCode", type);
    if (id == 0x70) {
      a.put("thresholdSeconds", r.u16());
      a.put("threshold1", r.u16());
      a.put("threshold2", r.u16());
    } else {
      a.put("level", r.u8());
      a.put("detailHex", hex(r.bytes(5)));
    }
    a.put("speed", r.u8());
    a.put("altitude", r.u16());
    a.put("latitude", r.u32() / 1e6);
    a.put("longitude", r.u32() / 1e6);
    a.put("time", time(r.bytes(6)));
    a.put("vehicleStatus", r.u16());
    a.put("identifierHex", hex(r.bytes(16)));
    if (r.remaining() > 0) a.put("extensionHex", hex(r.bytes(r.remaining())));
    return a;
  }

  private static List<String> bits(long flags, String[] names) {
    List<String> result = new ArrayList<>();
    for (int i = 0; i < names.length; i++) if ((flags & (1L << i)) != 0) result.add(names[i]);
    return result;
  }

  private static String hex(byte[] b) {
    return HexFormat.of().formatHex(b);
  }
}
