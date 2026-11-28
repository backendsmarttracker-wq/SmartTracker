const ACRONYMS: Record<string, string> = { gps: "GPS", sos: "SOS", acc: "ACC", gsm: "GSM", obd: "OBD", adas: "ADAS", dms: "DMS", sim: "SIM", poi: "POI", ai: "AI" };

/** Types whose generated wording reads poorly; everything else is derived from the type name. */
const LABELS: Record<string, string> = {
  GEOFENCE_ENTER: "Geofence entered", GEOFENCE_EXIT: "Geofence exited", POI_ENTER: "Place (POI) entered", POI_EXIT: "Place (POI) exited",
  DEVICE_TAMPER: "Device tamper", TOWING: "Towing", GPS_JAMMING: "GPS jamming", POWER_RESTORED: "Power restored", POWER_CUT: "Power cut",
  IDLE_EXCEEDED: "Excessive idling", HARSH_ACCEL: "Harsh acceleration", HARSH_BRAKE: "Harsh braking", DEVICE_OFFLINE: "Device offline",
  LICENCE_EXPIRY: "Licence expiry", LICENCE_RENEWAL_FAILED: "Licence renewal failed",
  VIDEO_FORWARD_COLLISION: "Forward collision warning", VIDEO_LANE_DEPARTURE: "Lane departure", VIDEO_TAILGATING: "Unsafe following distance", VIDEO_PEDESTRIAN_COLLISION: "Pedestrian collision warning",
  VIDEO_DRIVER_FATIGUE: "Driver fatigue", VIDEO_DRIVER_DISTRACTION: "Driver distraction", VIDEO_PHONE_USE: "Driver phone use", VIDEO_SMOKING: "Driver smoking", VIDEO_SEATBELT: "Seatbelt violation", VIDEO_CAMERA_OBSTRUCTION: "Camera obstruction", VIDEO_SIGNAL_LOSS: "Video signal loss", VIDEO_STORAGE_FAILURE: "Recorder storage failure",
};

/** "IGNITION_OFF", "gpsSignalLoss" or "ignition anomaly" → "Ignition off", "GPS signal loss", "Ignition anomaly". */
export function alertLabel(value: unknown, fallback = "Alert") {
  const known = typeof value === "string" ? LABELS[value.trim().toUpperCase()] : undefined;
  if (known) return known;
  const raw = value == null || value === "" ? fallback : String(value);
  const words = raw
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .split(/[^A-Za-z0-9]+/)
    .filter(Boolean)
    .map((word) => word.toLowerCase());
  const text = words.map((word) => ACRONYMS[word] ?? word).join(" ");
  return text ? text.charAt(0).toUpperCase() + text.slice(1) : fallback;
}

/** "HIGH" → "High". */
export function severityLabel(value: unknown) {
  const text = String(value ?? "").toLowerCase();
  return text ? text.charAt(0).toUpperCase() + text.slice(1) : "—";
}
