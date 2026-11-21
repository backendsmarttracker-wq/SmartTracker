const ACRONYMS: Record<string, string> = { gps: "GPS", sos: "SOS", acc: "ACC", gsm: "GSM", obd: "OBD", adas: "ADAS", dms: "DMS", sim: "SIM", poi: "POI", ai: "AI" };

/** "IGNITION_OFF", "gpsSignalLoss" or "ignition anomaly" → "Ignition off", "GPS signal loss", "Ignition anomaly". */
export function alertLabel(value: unknown, fallback = "Alert") {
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
