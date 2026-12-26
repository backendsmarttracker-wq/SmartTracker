import { objectIconImage } from "@/lib/objectIcons";
import { geocodeKey } from "@/lib/reverseGeocode";

/* Rules and wording for one live vehicle, shared by the live map and the fleet page. No React and no requests. */

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export type DeviceRow = Record<string, any>;

export const STATUS_COLOR: Record<string, string> = {
  moving: "#22C55E",
  stopped: "#EF334A",
  idle: "#F59E0B",
  offline: "#94A3B8",
};

// Pills share the map markers' colours, so a status reads the same in the list and on the map.
export const STATUS_FILTERS = [
  { key: "all", label: "All", color: "#1d4ed8" },
  { key: "moving", label: "Moving", color: STATUS_COLOR.moving },
  { key: "idle", label: "Idle", color: STATUS_COLOR.idle },
  { key: "stopped", label: "Stopped", color: STATUS_COLOR.stopped },
  { key: "offline", label: "Inactive", color: STATUS_COLOR.offline },
] as const;

export const CONNECTIVITY_FILTERS = [
  { key: "online", label: "Online", color: STATUS_COLOR.moving },
  { key: "disconnected", label: "Offline", color: STATUS_COLOR.stopped },
  { key: "never", label: "Never connected", color: STATUS_COLOR.offline },
] as const;

export type StatusMode = "motion" | "connectivity";
export type StatusFilterKey =
  | (typeof STATUS_FILTERS)[number]["key"]
  | (typeof CONNECTIVITY_FILTERS)[number]["key"];
export type StatusCounts = Record<StatusFilterKey, number>;

/** Connectivity: Online (reporting now, with or without a GPS fix), Offline, Never connected. */
export function connectivityKey(
  telem: DeviceRow | null,
): (typeof CONNECTIVITY_FILTERS)[number]["key"] {
  if (!telem || latestTime(telem) == null) return "never";
  if (!isRecentlyReporting(telem)) return "disconnected";
  return "online";
}

export function statusMatches(telem: DeviceRow | null, key: StatusFilterKey) {
  if (key === "all") return true;
  return STATUS_FILTERS.some((item) => item.key === key)
    ? statKey(telem) === key
    : connectivityKey(telem) === key;
}

export type FleetSnapshot = {
  total?: number;
  online?: number;
  offline?: number;
  neverReported?: number;
  onlineNoGps?: number;
  motion?: { moving?: number; idle?: number; stopped?: number; inactive?: number };
};

export function snapshotCounts(fleet: FleetSnapshot): StatusCounts | null {
  const motion = fleet.motion;
  if (typeof fleet.total !== "number" || !motion) return null;
  const n = (value: unknown) => (typeof value === "number" && Number.isFinite(value) ? value : 0);
  return {
    all: fleet.total,
    moving: n(motion.moving),
    idle: n(motion.idle),
    stopped: n(motion.stopped),
    offline: n(motion.inactive),
    online: n(fleet.online),
    disconnected: n(fleet.offline),
    never: n(fleet.neverReported),
  };
}

export function statKey(
  telem: DeviceRow | null,
): "moving" | "stopped" | "idle" | "offline" {
  if (!telem || !isRecentlyReporting(telem)) return "offline";
  const spd = Number(telem.speedKph ?? 0);
  if (spd > 5) return "moving";
  if (isIgnitionOn(telem)) return "idle";
  return "stopped";
}

export const FLEET_SORTS = [
  { key: "updated", label: "Last update" },
  { key: "name", label: "Name" },
  { key: "status", label: "Status" },
  { key: "speed", label: "Speed" },
] as const;
export const STATUS_RANK = { moving: 0, idle: 1, stopped: 2, offline: 3 } as const;

/** Fleet list order; ties always fall back to the vehicle name so the list never reshuffles between refreshes. */
export function compareFleet(a: DeviceRow, b: DeviceRow, sort: string, telemetry: Record<string, DeviceRow | null | undefined>) {
  const ta = telemetry[a.id] ?? null, tb = telemetry[b.id] ?? null;
  const byName = shortName(a).localeCompare(shortName(b), undefined, { numeric: true, sensitivity: "base" });
  if (sort === "name") return byName;
  if (sort === "status") return STATUS_RANK[statKey(ta)] - STATUS_RANK[statKey(tb)] || byName;
  // Only a live, moving vehicle has a current speed; a stale reading would rank parked vehicles first.
  if (sort === "speed") return (isMoving(tb) ? Number(tb?.speedKph ?? 0) : 0) - (isMoving(ta) ? Number(ta?.speedKph ?? 0) : 0) || byName;
  return (latestTime(tb) ?? 0) - (latestTime(ta) ?? 0) || byName;
}

export function isMoving(telem: DeviceRow | null) {
  return isRecentlyReporting(telem) && Number(telem?.speedKph ?? 0) > 5;
}

export function isMotionActive(telem: DeviceRow | null) {
  if (!isRecentlyReporting(telem)) return false;
  const motion = String(
    telem?.motion ?? telem?.motionStatus ?? "",
  ).toLowerCase();
  return isMoving(telem) || motion === "moving" || motion === "updating";
}

export function isIgnitionOn(telem: DeviceRow | null) {
  if (!telem || !isRecentlyReporting(telem)) return false;
  return Boolean(telem.ignition) || isMoving(telem);
}

export function latestTime(telem: DeviceRow | null) {
  const value =
    telem?.lastCommunicationAt ??
    telem?.receivedAt ??
    telem?.eventTime ??
    telem?.timestamp ??
    telem?.updatedAt ??
    telem?.lastSeenAt;
  if (!value) return null;
  const time = new Date(value).getTime();
  return Number.isNaN(time) ? null : time;
}
export function gpsTime(telem: DeviceRow | null) {
  const at=Date.parse(String(telem?.positionTime ?? telem?.eventTime ?? ""));
  return Number.isFinite(at)?at:null;
}

export function isFixCurrent(telem: DeviceRow | null) {
  const at = gpsTime(telem);
  return at != null && Date.now() - at < 15 * 60 * 1000;
}

export function isRecentlyReporting(telem: DeviceRow | null) {
  const time = latestTime(telem);
  if (!time) return false;
  return Date.now() - time < 15 * 60 * 1000;
}

export function shortName(d: DeviceRow) {
  return String(d.name ?? d.vehiclePlate ?? d.imei ?? "Vehicle");
}

export function markerLabel(d: DeviceRow) {
  return shortName(d).replace(/\s+/g, "_");
}

export function cardObjectIcon(d: DeviceRow) {
  if (String(d.deviceType ?? "").toLowerCase() === "dashcam")
    return "/dashcam-object-icon.png";
  return objectIconImage(
    d.objectIcon ?? d.icon ?? d.assetIcon ?? d.vehicleType ?? "car",
  );
}

export function timeAgo(value?: string | null) {
  if (!value) return "No data yet";
  const then = new Date(value).getTime();
  if (Number.isNaN(then)) return "No data yet";
  const seconds = Math.max(0, Math.floor((Date.now() - then) / 1000));
  if (seconds < 60) return "just now";
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} h ago`;
  const days = Math.floor(hours / 24);
  return `${days} day${days === 1 ? "" : "s"} ago`;
}


export function formatNotificationTime(value?: string | null) {
  if (!value) return "--";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "--";
  return date.toLocaleString([], {
    month: "short",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
}

export function compactAlertType(value: unknown) {
  const raw = fieldText(value, "event");
  return raw
    .toLowerCase()
    .split(/[^a-z0-9]+/)
    .filter(Boolean)
    .map((part, index) =>
      index === 0 ? part : `${part.charAt(0).toUpperCase()}${part.slice(1)}`,
    )
    .join("");
}

export function statusText(telem: DeviceRow | null) {
  const key = statKey(telem);
  if (key === "moving")
    return `Moving: ${Math.round(Number(telem?.speedKph ?? 0))} km/h`;
  if (key === "idle")
    return isRecentlyReporting(telem)
      ? `Online: ${timeAgo(telem?.receivedAt ?? telem?.eventTime)}`
      : `Idle: ${timeAgo(telem?.receivedAt ?? telem?.eventTime)}`;
  if (key === "stopped")
    return `Stopped: ${timeAgo(telem?.receivedAt ?? telem?.eventTime)}`;
  return `Disconnected: ${timeAgo(telem?.receivedAt ?? telem?.eventTime)}`;
}

export function numberFrom(...values: unknown[]) {
  for (const value of values) {
    if (value == null || value === "") continue;
    const number = Number(String(value).replace(/[^0-9.-]/g, ""));
    if (Number.isFinite(number) && number >= 0) return number;
  }
  return null;
}



/** What the tracker itself reported, ready to show; null means it does not report that value. */
export type VehicleFacts = {
  ignition: "On" | "Off" | null;
  speed: string | null;
  voltage: string | null;
  trackerBattery: "OK" | "Low" | null;
  power: "Connected" | "Cut" | null;
  odometer: string | null;
  satellites: string | null;
};

/** The single reading of a telemetry row used by the fleet card, the map card and the details drawer. */
export function vehicleFacts(telem: DeviceRow | null | undefined): VehicleFacts {
  const t = telem ?? null;
  const voltageMv = Number(t?.voltageMv ?? 0);
  const odometerM = numberFrom(t?.odometerM);
  return {
    ignition: t?.ignition || isMoving(t) ? "On" : t?.ignition == null ? null : "Off",
    speed: t?.speedKph != null ? `${Math.round(Number(t.speedKph))} km/h` : null,
    voltage: voltageMv >= MIN_VEHICLE_MV ? `${(voltageMv / 1000).toFixed(2)} V` : null,
    trackerBattery: t?.lowInternalBattery == null ? null : t.lowInternalBattery ? "Low" : "OK",
    power: t?.powerCut == null ? null : t.powerCut ? "Cut" : "Connected",
    odometer: odometerM ? `${Math.round(odometerM / 1000).toLocaleString()} km` : null,
    satellites: t?.satellites != null ? String(t.satellites) : null,
  };
}

/** Below this a voltage is a sensor glitch or the tracker's own cell, not a vehicle battery (same limit as the server). */
export const MIN_VEHICLE_MV = 6000;

export type PowerReading = { label: string; value: string; title: string; tone?: "good" | "bad" };
/** The best power fact a tracker gives: a power cut, else vehicle voltage, else its own battery or supply state. */
export function powerReading(facts: VehicleFacts): PowerReading | null {
  if (facts.power === "Cut") return { label: "Power", value: "Cut", title: "The tracker reports that vehicle power is disconnected", tone: "bad" };
  if (facts.voltage) return { label: "Battery", value: facts.voltage, title: "Vehicle battery voltage" };
  if (facts.trackerBattery) return { label: "Tracker battery", value: facts.trackerBattery, title: "The tracker's own battery. This tracker does not report vehicle voltage", tone: facts.trackerBattery === "Low" ? "bad" : undefined };
  if (facts.power) return { label: "Power", value: "On", title: "The tracker is connected to vehicle power" };
  return null;
}

export function motionText(telem: DeviceRow | null) {
  if (!isRecentlyReporting(telem)) return "DISCONNECTED";
  if (isMoving(telem)) return "MOVING";
  if (isRecentlyReporting(telem)) return "UPDATING";
  return "STOPPED";
}

export function coords(telem: DeviceRow | null) {
  if (telem?.latitude == null || telem?.longitude == null)
    return "Coordinates unavailable";
  return `(${Number(telem.latitude).toFixed(6)}, ${Number(telem.longitude).toFixed(6)})`;
}

export function addressKey(telem: DeviceRow | null) {
  return geocodeKey(telem?.latitude, telem?.longitude);
}

export function locationLine(
  d: DeviceRow,
  telem: DeviceRow | null,
  resolvedAddress?: string,
) {
  return (
    resolvedAddress ||
    telem?.address ||
    telem?.lastAddress ||
    d.currentAddress ||
    d.lastAddress ||
    coords(telem)
  );
}

export function fieldText(...values: unknown[]) {
  for (const value of values) {
    if (value == null || value === "") continue;
    return String(value);
  }
  return "NA";
}

/** "Plate - Name" when both exist and differ, else whichever exists. */
export function hoverLabel(d: DeviceRow) {
  const plate = String(d.vehiclePlate ?? d.plateNumber ?? "").trim();
  const name = String(d.name ?? "").trim();
  if (plate && name && plate.toLowerCase() !== name.toLowerCase()) return `${plate} - ${name}`;
  return plate || name || "Vehicle";
}

export const CARD_TONE: Record<string, string> = { moving: "#16a34a", idle: "#d97706", stopped: "#e5484d", offline: "#64748b" };
export const CARD_MOTION: Record<string, string> = { moving: "Moving", idle: "Idle", stopped: "Stopped", offline: "Inactive" };

/** Focused-vehicle card: header, state, device, warnings, value tiles and location. Every value is escaped. */
export function vehicleCardHtml(d: DeviceRow, t: DeviceRow, key: string, location: string, coordinateText: string) {
  const online = isRecentlyReporting(t);
  const seen = t.receivedAt ?? t.eventTime;
  const facts = vehicleFacts(t);
  const power = powerReading(facts);
  const updated = seen ? new Date(seen).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" }) : "Never";
  const tile = (label: string, value: string | null, hue: string) =>
    `<div class="st-vcard-tile" style="--hue:${hue}"><span>${escapeHtml(label)}</span><strong${value ? "" : ' class="is-none"'}>${escapeHtml(value ?? "—")}</strong></div>`;
  const plate = String(d.vehiclePlate ?? d.plateNumber ?? "").trim();
  const device = [d.model, d.imei ? `IMEI ${d.imei}` : null].filter(Boolean).join(" · ");
  const lat = Number(t.latitude), lng = Number(t.longitude);
  return `
    <div class="st-vcard">
      <div class="st-vcard-head"><strong>${escapeHtml(plate || shortName(d))}</strong>${plate && d.name && plate !== d.name ? `<span>${escapeHtml(d.name)}</span>` : ""}</div>
      <div class="st-vcard-state">
        <span style="color:${CARD_TONE[key]}"><i style="background:${CARD_TONE[key]}"></i>${online ? "Online" : "Offline"} · ${CARD_MOTION[key]}</span>
        <span class="st-vcard-muted">${escapeHtml(timeAgo(seen))}</span>
      </div>
      ${device ? `<div class="st-vcard-device">Device · ${escapeHtml(device)}</div>` : ""}
      ${online ? "" : `<div class="st-vcard-warning">No signal · last report ${escapeHtml(timeAgo(seen))}</div>`}
      <div class="st-vcard-tiles">
        ${tile(online ? "Speed" : "Last speed", facts.speed, "#4f46e5")}
        ${tile(online ? "Ignition" : "Last ignition", facts.ignition, "#d97706")}
        ${tile("Odometer", facts.odometer, "#0284c7")}
        ${tile(power?.label ?? "Battery", power?.value ?? null, "#059669")}
      </div>
      <div class="st-vcard-location">
        <div class="st-vcard-muted">Updated ${escapeHtml(updated)}</div>
        <div class="st-vcard-address">${escapeHtml(location || coordinateText)}</div>
        ${Number.isFinite(lat) && Number.isFinite(lng) ? `<div class="st-vcard-coords"><a href="https://www.google.com/maps?q=${lat},${lng}" target="_blank" rel="noopener noreferrer">Open location ↗</a></div>` : ""}
      </div>
      ${d.driverName ? `<div class="st-vcard-row">Driver <strong>${escapeHtml(d.driverName)}</strong></div>` : ""}
      <div class="st-vcard-actions">
        <a href="/app/history?deviceId=${encodeURIComponent(d.id)}">History</a>
        <a href="/app/devices/${encodeURIComponent(d.id)}">Device details</a>
      </div>
    </div>`;
}

export function escapeHtml(value: unknown) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#039;");
}

export function telemetrySocketUrl() {
  const apiBase = process.env.NEXT_PUBLIC_API_BASE_URL;
  const wsBase = apiBase
    ? apiBase.replace(/^http/, "ws")
    : `${window.location.protocol === "https:" ? "wss" : "ws"}://${window.location.host}`;
  return `${wsBase}/ws/websocket`;
}

export function parseStompBodies(frame: string) {
  return frame
    .split("\0")
    .map((part) => part.trim())
    .filter((part) => part.startsWith("MESSAGE"))
    .map((part) => {
      const bodyStart = part.indexOf("\n\n");
      if (bodyStart < 0) return null;
      try {
        return JSON.parse(part.slice(bodyStart + 2)) as DeviceRow;
      } catch {
        return null;
      }
    })
    .filter((body): body is DeviceRow => Boolean(body));
}

export function mergeTelemetry(
  previous: DeviceRow | undefined,
  next: DeviceRow | null,
) {
  if (!next) return previous;
  if (!previous) return next;
  const previousTime = latestTime(previous) ?? 0;
  const nextTime = latestTime(next) ?? 0;
  if (previousTime > 0 && nextTime > 0 && nextTime < previousTime)
    return previous;
  const positionTime = next.latitude != null && next.longitude != null ? next.positionTime ?? next.eventTime : previous.positionTime ?? previous.eventTime;
  const ignition = next.ignition ?? previous.ignition;
  // A report without speed keeps the last one only while the fix behind it is current; the server applies the same rule.
  const fixCurrent = Math.abs(Date.parse(String(next.eventTime)) - Date.parse(String(positionTime))) < 2 * 60 * 1000;
  return {
    ...previous,
    ...next,
    positionTime,
    ignition,
    latitude: next.latitude ?? previous.latitude,
    longitude: next.longitude ?? previous.longitude,
    altitudeM: next.altitudeM ?? previous.altitudeM,
    speedKph: next.speedKph ?? (fixCurrent ? previous.speedKph : ignition === false ? 0 : null),
    headingDeg: next.headingDeg ?? previous.headingDeg,
    accuracyM: next.accuracyM ?? previous.accuracyM,
    satellites: next.satellites ?? previous.satellites,
    // Trackers send 0 while the supply settles; that is not a reading.
    voltageMv: Number(next.voltageMv ?? 0) >= MIN_VEHICLE_MV ? next.voltageMv : previous.voltageMv,
    gsmSignal: next.gsmSignal ?? previous.gsmSignal,
    odometerM: next.odometerM ?? previous.odometerM,
    powerCut: next.powerCut ?? previous.powerCut,
    lowInternalBattery: next.lowInternalBattery ?? previous.lowInternalBattery,
  };
}

/**
 * Fuel line for a vehicle row. The server only sends fuel for vehicles whose licence includes fuel, so a vehicle
 * without a fuel licence, or with no tank set up, shows no fuel line at all.
 */
export function vehicleFuelText(fuel?: DeviceRow): string | null {
  if (!fuel || fuel.state === "NOT_CONFIGURED" || fuel.state === "UNLICENSED") return null;
  if (fuel.complete === false) return "Fuel unavailable · incomplete tank readings";
  const parts: string[] = [];
  if (fuel.fuelLiters != null) parts.push(`${Number(fuel.fuelLiters).toFixed(1)} L`);
  if (fuel.tankCapacityLiters != null) parts.push(`of ${Number(fuel.tankCapacityLiters).toFixed(0)} L`);
  if (fuel.fuelLevelPct != null) parts.push(`${Number(fuel.fuelLevelPct).toFixed(0)}%`);
  return (parts.join(" · ") || "Fuel unavailable") + (fuel.stale ? " · stale" : "");
}
/** The same reading shortened for the card's fuel chip; the full text is its tooltip. */
export function vehicleFuelShort(fuel?: DeviceRow): string {
  if (!fuel || fuel.complete === false) return "—";
  if (fuel.fuelLevelPct != null) return `${Number(fuel.fuelLevelPct).toFixed(0)}%`;
  if (fuel.fuelLiters != null) return `${Number(fuel.fuelLiters).toFixed(0)} L`;
  return "—";
}
/** Camera line: only vehicles whose licence includes video and that have a camera assigned. */
export function vehicleCameraText(camera?: DeviceRow): string | null {
  if (!camera) return null;
  const status = String(camera.status ?? "").trim();
  return `Camera${status ? ` · ${status[0].toUpperCase()}${status.slice(1).toLowerCase()}` : ""}`;
}
