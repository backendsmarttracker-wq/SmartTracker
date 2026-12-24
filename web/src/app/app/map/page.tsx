"use client";

import { useState, useMemo, useEffect, useCallback, useRef, memo, type PointerEvent as ReactPointerEvent } from "react";
import { useVirtualizer } from "@tanstack/react-virtual";
import CommandsDialog from "@/components/signature/CommandsDialog";
import { cleanCarrier, cleanSim } from "@/lib/simText";
import dynamic from "next/dynamic";
import Image from "next/image";
import Link from "next/link";
import { LuArrowUpDown } from "react-icons/lu";
import { alertLabel } from "@/lib/alertLabel";
import { useRouter } from "next/navigation";
import {
  FiActivity,
  FiSliders,
  FiMaximize,
  FiAlertTriangle,
  FiBattery,
  FiCamera,
  FiCopy,
  FiDroplet,
  FiInfo,
  FiBookmark,
  FiChevronLeft,
  FiChevronsLeft,
  FiChevronsRight,
  FiLock,
  FiMapPin,
  FiHexagon,
  FiNavigation,
  FiPlay,
  FiRefreshCw,
  FiSearch,
  FiShare2,
  FiUser,
  FiX,
  FiWifi,
  FiPower,
  FiCrosshair,
  FiClock,
} from "react-icons/fi";
import HistorySearch from "@/components/signature/HistorySearch";
import RouteDownloads from "@/components/signature/RouteDownloads";
import MapFuelPanel from "@/components/signature/MapFuelPanel";
import MapTripsPanel from "@/components/signature/MapTripsPanel";
import { useSearchParams } from "next/navigation";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { canManageDevices, canReadModule } from "@/components/signature/access";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import LiveStreamModal from "@/components/LiveStreamModal";
import type { MarkerData } from "@/components/MapboxMap";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { realtimeSession, subscribeFrames } from "@/lib/realtimeTicket";
import { objectIconImage } from "@/lib/objectIcons";
import { geocodeKey, reverseGeocode } from "@/lib/reverseGeocode";
import { MapOptions, useLiveMapTools } from "@/components/signature/LiveMapTools";
import ShareLocationDialog from "@/components/signature/ShareLocationDialog";
import { traceGeometry, validTracePoint, type TracePoint } from "@/lib/gpsTrace";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey } from "@/lib/scopedReadCache";

const MapboxMap = dynamic(() => import("@/components/MapboxMap"), {
  ssr: false,
});

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type DeviceRow = Record<string, any>;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type LiveTabRow = Record<string, any>;

const STATUS_COLOR: Record<string, string> = {
  moving: "#22C55E",
  stopped: "#EF334A",
  idle: "#F59E0B",
  offline: "#94A3B8",
};

const MAP_STYLES = [
  {
    id: "streets",
    label: "Streets",
    style: "mapbox://styles/mapbox/streets-v12",
  },
  {
    id: "satellite",
    label: "Satellite",
    style: "mapbox://styles/mapbox/satellite-v9",
  },
  {
    id: "hybrid",
    label: "Hybrid",
    style: "mapbox://styles/mapbox/satellite-streets-v12",
  },
  { id: "dark", label: "Dark", style: "mapbox://styles/mapbox/dark-v11" },
  { id: "light", label: "Light", style: "mapbox://styles/mapbox/light-v11" },
  {
    id: "outdoors",
    label: "Outdoors",
    style: "mapbox://styles/mapbox/outdoors-v12",
  },
];

// Pills share the map markers' colours, so a status reads the same in the list and on the map.
const STATUS_FILTERS = [
  { key: "all", label: "All", color: "#1d4ed8" },
  { key: "moving", label: "Moving", color: STATUS_COLOR.moving },
  { key: "idle", label: "Idle", color: STATUS_COLOR.idle },
  { key: "stopped", label: "Stopped", color: STATUS_COLOR.stopped },
  { key: "offline", label: "Inactive", color: STATUS_COLOR.offline },
] as const;

const CONNECTIVITY_FILTERS = [
  { key: "online", label: "Online", color: STATUS_COLOR.moving },
  { key: "disconnected", label: "Offline", color: STATUS_COLOR.stopped },
  { key: "never", label: "Never connected", color: STATUS_COLOR.offline },
] as const;

type StatusMode = "motion" | "connectivity";
type StatusFilterKey =
  | (typeof STATUS_FILTERS)[number]["key"]
  | (typeof CONNECTIVITY_FILTERS)[number]["key"];
type StatusCounts = Record<StatusFilterKey, number>;

/** Connectivity: Online (reporting now, with or without a GPS fix), Offline, Never connected. */
function connectivityKey(
  telem: DeviceRow | null,
): (typeof CONNECTIVITY_FILTERS)[number]["key"] {
  if (!telem || latestTime(telem) == null) return "never";
  if (!isRecentlyReporting(telem)) return "disconnected";
  return "online";
}

function statusMatches(telem: DeviceRow | null, key: StatusFilterKey) {
  if (key === "all") return true;
  return STATUS_FILTERS.some((item) => item.key === key)
    ? statKey(telem) === key
    : connectivityKey(telem) === key;
}

type FleetSnapshot = {
  total?: number;
  online?: number;
  offline?: number;
  neverReported?: number;
  onlineNoGps?: number;
  motion?: { moving?: number; idle?: number; stopped?: number; inactive?: number };
};

function snapshotCounts(fleet: FleetSnapshot): StatusCounts | null {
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

function statKey(
  telem: DeviceRow | null,
): "moving" | "stopped" | "idle" | "offline" {
  if (!telem || !isRecentlyReporting(telem)) return "offline";
  const spd = Number(telem.speedKph ?? 0);
  if (spd > 5) return "moving";
  if (isIgnitionOn(telem)) return "idle";
  return "stopped";
}

const FLEET_SORTS = [
  { key: "updated", label: "Last update" },
  { key: "name", label: "Name" },
  { key: "status", label: "Status" },
  { key: "speed", label: "Speed" },
] as const;
const STATUS_RANK = { moving: 0, idle: 1, stopped: 2, offline: 3 } as const;

/** Fleet list order; ties always fall back to the vehicle name so the list never reshuffles between refreshes. */
function compareFleet(a: DeviceRow, b: DeviceRow, sort: string, telemetry: Record<string, DeviceRow | null | undefined>) {
  const ta = telemetry[a.id] ?? null, tb = telemetry[b.id] ?? null;
  const byName = shortName(a).localeCompare(shortName(b), undefined, { numeric: true, sensitivity: "base" });
  if (sort === "name") return byName;
  if (sort === "status") return STATUS_RANK[statKey(ta)] - STATUS_RANK[statKey(tb)] || byName;
  // Only a live, moving vehicle has a current speed; a stale reading would rank parked vehicles first.
  if (sort === "speed") return (isMoving(tb) ? Number(tb?.speedKph ?? 0) : 0) - (isMoving(ta) ? Number(ta?.speedKph ?? 0) : 0) || byName;
  return (latestTime(tb) ?? 0) - (latestTime(ta) ?? 0) || byName;
}

function isMoving(telem: DeviceRow | null) {
  return isRecentlyReporting(telem) && Number(telem?.speedKph ?? 0) > 5;
}

function isMotionActive(telem: DeviceRow | null) {
  if (!isRecentlyReporting(telem)) return false;
  const motion = String(
    telem?.motion ?? telem?.motionStatus ?? "",
  ).toLowerCase();
  return isMoving(telem) || motion === "moving" || motion === "updating";
}

function isIgnitionOn(telem: DeviceRow | null) {
  if (!telem || !isRecentlyReporting(telem)) return false;
  return Boolean(telem.ignition) || isMoving(telem);
}

function latestTime(telem: DeviceRow | null) {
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
function gpsTime(telem: DeviceRow | null) {
  const at=Date.parse(String(telem?.positionTime ?? telem?.eventTime ?? ""));
  return Number.isFinite(at)?at:null;
}

function isFixCurrent(telem: DeviceRow | null) {
  const at = gpsTime(telem);
  return at != null && Date.now() - at < 15 * 60 * 1000;
}

function isRecentlyReporting(telem: DeviceRow | null) {
  const time = latestTime(telem);
  if (!time) return false;
  return Date.now() - time < 15 * 60 * 1000;
}

function shortName(d: DeviceRow) {
  return String(d.name ?? d.vehiclePlate ?? d.imei ?? "Vehicle");
}

function markerLabel(d: DeviceRow) {
  return shortName(d).replace(/\s+/g, "_");
}

function cardObjectIcon(d: DeviceRow) {
  if (String(d.deviceType ?? "").toLowerCase() === "dashcam")
    return "/dashcam-object-icon.png";
  return objectIconImage(
    d.objectIcon ?? d.icon ?? d.assetIcon ?? d.vehicleType ?? "car",
  );
}

function timeAgo(value?: string | null) {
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


function formatNotificationTime(value?: string | null) {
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

function compactAlertType(value: unknown) {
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

function statusText(telem: DeviceRow | null) {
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

function numberFrom(...values: unknown[]) {
  for (const value of values) {
    if (value == null || value === "") continue;
    const number = Number(String(value).replace(/[^0-9.-]/g, ""));
    if (Number.isFinite(number) && number >= 0) return number;
  }
  return null;
}



/** What the tracker itself reported, ready to show; null means it does not report that value. */
type VehicleFacts = {
  ignition: "On" | "Off" | null;
  speed: string | null;
  voltage: string | null;
  trackerBattery: "OK" | "Low" | null;
  power: "Connected" | "Cut" | null;
  odometer: string | null;
  satellites: string | null;
};

/** The single reading of a telemetry row used by the fleet card, the map card and the details drawer. */
function vehicleFacts(telem: DeviceRow | null | undefined): VehicleFacts {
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
const MIN_VEHICLE_MV = 6000;

type PowerReading = { label: string; value: string; title: string; tone?: "good" | "bad" };
/** The best power fact a tracker gives: a power cut, else vehicle voltage, else its own battery or supply state. */
function powerReading(facts: VehicleFacts): PowerReading | null {
  if (facts.power === "Cut") return { label: "Power", value: "Cut", title: "The tracker reports that vehicle power is disconnected", tone: "bad" };
  if (facts.voltage) return { label: "Battery", value: facts.voltage, title: "Vehicle battery voltage" };
  if (facts.trackerBattery) return { label: "Tracker battery", value: facts.trackerBattery, title: "The tracker's own battery. This tracker does not report vehicle voltage", tone: facts.trackerBattery === "Low" ? "bad" : undefined };
  if (facts.power) return { label: "Power", value: "On", title: "The tracker is connected to vehicle power" };
  return null;
}

function motionText(telem: DeviceRow | null) {
  if (!isRecentlyReporting(telem)) return "DISCONNECTED";
  if (isMoving(telem)) return "MOVING";
  if (isRecentlyReporting(telem)) return "UPDATING";
  return "STOPPED";
}

function coords(telem: DeviceRow | null) {
  if (telem?.latitude == null || telem?.longitude == null)
    return "Coordinates unavailable";
  return `(${Number(telem.latitude).toFixed(6)}, ${Number(telem.longitude).toFixed(6)})`;
}

function addressKey(telem: DeviceRow | null) {
  return geocodeKey(telem?.latitude, telem?.longitude);
}

function locationLine(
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

function fieldText(...values: unknown[]) {
  for (const value of values) {
    if (value == null || value === "") continue;
    return String(value);
  }
  return "NA";
}

/** "Plate - Name" when both exist and differ, else whichever exists. */
function hoverLabel(d: DeviceRow) {
  const plate = String(d.vehiclePlate ?? d.plateNumber ?? "").trim();
  const name = String(d.name ?? "").trim();
  if (plate && name && plate.toLowerCase() !== name.toLowerCase()) return `${plate} - ${name}`;
  return plate || name || "Vehicle";
}

/** Panels over the map that the vehicle card must stay clear of. */
const CARD_AVOID = ["#st-vehicle-panel", ".st-map-dock", ".st-map-tools", ".st-exit-focus", ".st-live-drawer", ".st-map-options", ".st-vdetails", ".st-live-filter[open] > .st-popover"];

const CARD_TONE: Record<string, string> = { moving: "#16a34a", idle: "#d97706", stopped: "#e5484d", offline: "#64748b" };
const CARD_MOTION: Record<string, string> = { moving: "Moving", idle: "Idle", stopped: "Stopped", offline: "Inactive" };

/** Focused-vehicle card: header, state, device, warnings, value tiles and location. Every value is escaped. */
function vehicleCardHtml(d: DeviceRow, t: DeviceRow, key: string, location: string, coordinateText: string) {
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

function escapeHtml(value: unknown) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#039;");
}

function telemetrySocketUrl() {
  const apiBase = process.env.NEXT_PUBLIC_API_BASE_URL;
  const wsBase = apiBase
    ? apiBase.replace(/^http/, "ws")
    : `${window.location.protocol === "https:" ? "wss" : "ws"}://${window.location.host}`;
  return `${wsBase}/ws/websocket`;
}

function parseStompBodies(frame: string) {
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

function mergeTelemetry(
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

function Toast({ msg, onDone }: { msg: string; onDone: () => void }) {
  useEffect(() => {
    const t = setTimeout(onDone, 2800);
    return () => clearTimeout(t);
  }, [onDone]);
  return (
    <div
      className="fixed bottom-6 left-1/2 z-50 flex -translate-x-1/2 items-center gap-3 rounded-lg px-5 py-3 text-sm font-medium text-white shadow-xl"
      style={{ background: "#061337" }}
    >
      {msg}
      <button onClick={onDone} aria-label="Close notification">
        <FiX size={14} />
      </button>
    </div>
  );
}

function VehicleDetailsModal({
  device,
  telem,
  fuel,
  address,
  onClose,
  onControl,
}: {
  device: DeviceRow;
  telem: DeviceRow | null;
  fuel?: DeviceRow;
  address: string;
  onClose: () => void;
  onControl?: (device: DeviceRow, action: "immobilise" | "mobilise") => void;
}) {
  const [alerts, setAlerts] = useState<DeviceRow[]>([]);
  const [driver, setDriver] = useState<DeviceRow | null>(null);
  const [loading, setLoading] = useState(true);
  // Live refreshes hand in a new device object every few seconds; details reload only when the vehicle changes.
  const detailsId = String(device.id);
  const linkedDriverId = String(device.driverId ?? device.assignedDriverId ?? "");
  const linkedDriverName = String(device.driverName ?? "").toLowerCase();

  useEffect(() => {
    let cancelled = false;
    const loadDetails = async () => {
      setLoading(true);
      setAlerts([]);
      const [alertsResponse, driversResponse] = await Promise.all(
        [
          fetch(
            `/api/telemetry?type=alerts&deviceId=${encodeURIComponent(detailsId)}&unacknowledgedOnly=false`,
            { cache: "no-store" },
          ).catch(() => null),
          fetch("/api/drivers", { cache: "no-store" }).catch(() => null),
        ],
      );
      if (cancelled) return;
      if (alertsResponse?.ok) {
        const data = await alertsResponse.json().catch(() => []);
        setAlerts(Array.isArray(data) ? data : (data?.content ?? []));
      }
      if (driversResponse?.ok) {
        const data = await driversResponse.json().catch(() => []);
        const rows: DeviceRow[] = Array.isArray(data)
          ? data
          : (data?.content ?? []);
        const driverId = linkedDriverId;
        const driverName = linkedDriverName;
        setDriver(
          rows.find((row) => driverId && String(row.id) === driverId) ??
            rows.find(
              (row) =>
                driverName &&
                String(row.displayName ?? row.name ?? "").toLowerCase() ===
                  driverName,
            ) ??
            null,
        );
      }
      setLoading(false);
    };
    loadDetails();
    return () => {
      cancelled = true;
    };
  }, [detailsId, linkedDriverId, linkedDriverName]);

  useEffect(() => {
    const closeOnEscape = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", closeOnEscape);
    return () => window.removeEventListener("keydown", closeOnEscape);
  }, [onClose]);

  const driverScore = numberFrom(
    driver?.scoreTotal,
    driver?.score,
    device.driverScore,
  );
  const latestAlerts = [...alerts]
    .sort(
      (a, b) =>
        new Date(b.alertTime ?? b.receivedAt ?? 0).getTime() -
        new Date(a.alertTime ?? a.receivedAt ?? 0).getTime(),
    )
    .slice(0, 5);

  const [tab, setTab] = useState<"overview" | "sensors" | "device" | "alerts">("overview");
  const [commandsOpen, setCommandsOpen] = useState(false);
  const key = statKey(telem);
  const online = isRecentlyReporting(telem);
  const seen = telem?.receivedAt ?? telem?.eventTime;
  const lat = Number(telem?.latitude), lng = Number(telem?.longitude);
  const hasFix = Number.isFinite(lat) && Number.isFinite(lng) && !(lat === 0 && lng === 0);
  const satellites = numberFrom(telem?.satellites);
  const fixAt = hasFix ? gpsTime(telem) : null;
  const fixCurrent = online && hasFix && isFixCurrent(telem);
  const facts = vehicleFacts(telem);
  const power = powerReading(facts);
  const sim = cleanSim(device.simNumber ?? device.simCard);
  const fuelText = vehicleFuelText(fuel);
  const tiles: { label: string; value: string; hue: string; icon: React.ReactNode; tone?: "good" | "muted" }[] = [
    { label: "Speed", value: facts.speed ?? "—", hue: "indigo", icon: <FiActivity />, tone: facts.speed ? undefined : "muted" },
    { label: "Odometer", value: facts.odometer ?? "—", hue: "sky", icon: <FiNavigation />, tone: facts.odometer ? undefined : "muted" },
    { label: "Ignition", value: facts.ignition ?? "—", hue: "amber", icon: <FiPower />, tone: online && facts.ignition === "On" ? "good" : "muted" },
    { label: power?.label ?? "Vehicle battery", value: power?.value ?? "—", hue: "emerald", icon: <FiBattery />, tone: power ? undefined : "muted" },
    ...(fuelText ? [{ label: "Fuel", value: fuelText, hue: "teal", icon: <FiDroplet /> }] : []),
  ];
  const tabLabel = (id: string) =>
    id === "overview" ? "Overview" : id === "sensors" ? "Sensors" : id === "device" ? "Device" : "Alerts";
  const kv = (rows: [string, string][]) =>
    rows.map(([label, value]) => (
      <div key={label} className="st-vdetails-kv"><small>{label}</small><b>{value}</b></div>
    ));
  return (
    <div className="st-vdetails-backdrop" onMouseDown={onClose}>
      <section
        role="dialog"
        aria-modal="true"
        aria-label={`${shortName(device)} vehicle details`}
        onMouseDown={(event) => event.stopPropagation()}
        className="st-vdetails"
      >
        <header className="st-vdetails-head">
          <Image width={36} height={36} unoptimized src={cardObjectIcon(device)} alt="" className="st-vdetails-pic" />
          <div className="st-vdetails-titles">
            <h2>{shortName(device)}</h2>
            <p style={{ color: STATUS_COLOR[key] }}>
              <i style={{ background: STATUS_COLOR[key] }} />
              {online ? "Online" : "Offline"} · {statusText(telem)}
            </p>
          </div>
          <button type="button" onClick={onClose} className="st-icon-button" aria-label="Close vehicle details">
            <FiX size={18} />
          </button>
        </header>
        <div className="st-vdetails-tabs" role="tablist" aria-label="Vehicle details">
          {(["overview", "sensors", "device", "alerts"] as const).map((id) => (
            <button key={id} type="button" role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>
              {tabLabel(id)}
            </button>
          ))}
        </div>
        <div className="st-vdetails-body" role="tabpanel">
          {tab === "overview" && (
            <>
              {!online && seen && <p className="st-vdetails-note">Not reporting. These are the last known values, {timeAgo(seen)}.</p>}
              <div className="st-vdetails-tiles">
                {tiles.map((item) => (
                  <div key={item.label} className="st-vdetails-tile" data-hue={item.hue}>
                    <span className="st-vdetails-ico" aria-hidden="true">{item.icon}</span>
                    <span>
                      <small>{item.label}</small>
                      <b className={item.tone ? `is-${item.tone}` : undefined}>{item.value}</b>
                    </span>
                  </div>
                ))}
              </div>
              <div className="st-vdetails-box" data-hue="cyan">
                <div className="st-vdetails-boxhead"><FiMapPin aria-hidden="true" />Location</div>
                {address && address !== coords(telem) && <p className="st-vdetails-place">{address}</p>}
                <div className="st-vdetails-cols">
                  <span><small>Latitude</small><b>{hasFix ? lat.toFixed(6) : "—"}</b></span>
                  <span><small>Longitude</small><b>{hasFix ? lng.toFixed(6) : "—"}</b></span>
                  <span><small>Updated</small><b>{timeAgo(seen)}</b></span>
                </div>
                {hasFix && (
                  <a className="st-vdetails-link" href={`https://www.google.com/maps?q=${lat},${lng}`} target="_blank" rel="noopener noreferrer">
                    Open {shortName(device)} location ↗
                  </a>
                )}
              </div>
              <div className="st-vdetails-box st-vdetails-driver" data-hue="violet">
                <FiUser aria-hidden="true" />
                <span>
                  {driver ? (
                    <>
                      <b>{String(driver.displayName ?? driver.name ?? "Driver")}</b>
                      <small>{[driver.phone ?? driver.mobile, driverScore != null ? `Safety score ${Math.round(driverScore)}` : null].filter(Boolean).join(" · ") || "Driver"}</small>
                    </>
                  ) : (
                    <>
                      <b>No linked driver</b>
                      <small>Assign a driver to see driver details and scores.</small>
                    </>
                  )}
                </span>
              </div>
              {onControl && (
                <div className="st-vdetails-box st-vdetails-control">
                  <div className="st-vdetails-boxhead"><FiLock aria-hidden="true" />Remote control</div>
                  <p>Sent only while online and stationary. Confirm the vehicle is parked.</p>
                  <div className="st-vdetails-actions">
                    <button type="button" className="st-button st-danger" disabled={!online} onClick={() => onControl(device, "immobilise")}>Immobilise</button>
                    <button type="button" className="st-button" disabled={!online} onClick={() => onControl(device, "mobilise")} title="Restore engine">Restore</button>
                    <button type="button" className="st-button" onClick={() => setCommandsOpen(true)}>Commands</button>
                  </div>
                </div>
              )}
            </>
          )}
          {tab === "sensors" && (
            <>
              <div className="st-vdetails-pair">
                <div className={`st-vdetails-status ${fixCurrent && satellites !== 0 ? "is-good" : "is-warn"}`}>
                  <FiCrosshair aria-hidden="true" />
                  <span><small>GPS</small><b><i />{!hasFix ? "No fix" : !fixCurrent ? `Last fix ${timeAgo(fixAt != null ? new Date(fixAt).toISOString() : null)}` : satellites != null ? `${satellites} satellites` : "Fix"}</b></span>
                </div>
                <div className={`st-vdetails-status ${online ? "is-good" : "is-bad"}`}>
                  <FiWifi aria-hidden="true" />
                  <span><small>Network</small><b><i />{online ? "Online" : "Offline"}</b></span>
                </div>
              </div>
              {!online && seen && <p className="st-vdetails-note">Not reporting. These are the last known values, {timeAgo(seen)}.</p>}
              <div className="st-vdetails-box">
                {kv([
                  ["Ignition", facts.ignition ?? "Not reported"],
                  ["Vehicle battery", facts.voltage ?? "Not reported"],
                  ["Tracker battery", facts.trackerBattery ?? "Not reported"],
                  ["Vehicle power", facts.power ?? "Not reported"],
                  ["GSM signal", telem?.gsmSignal != null ? String(telem.gsmSignal) : "Not reported"],
                  ["GPS accuracy", telem?.accuracyM != null ? `${Math.round(Number(telem.accuracyM))} m` : "Not reported"],
                  ["Heading", telem?.headingDeg != null ? `${Math.round(Number(telem.headingDeg))}°` : "Not reported"],
                  ["Altitude", telem?.altitudeM != null ? `${Math.round(Number(telem.altitudeM))} m` : "Not reported"],
                  ["Odometer", facts.odometer ?? "Not reported"],
                  ...(fuelText ? [["Fuel", fuelText] as [string, string]] : []),
                ])}
              </div>
              <div className="st-vdetails-box" data-hue="indigo">
                <div className="st-vdetails-boxhead"><FiClock aria-hidden="true" />Report timestamps</div>
                <div className="st-vdetails-cols is-2">
                  <span><small>GPS fix</small><b>{fixAt != null ? new Date(fixAt).toLocaleString() : "—"}</b></span>
                  <span><small>Server received</small><b>{telem?.receivedAt ? new Date(telem.receivedAt).toLocaleString() : "—"}</b></span>
                </div>
              </div>
            </>
          )}
          {tab === "device" && (
            <div className="st-vdetails-box">
              {kv([
                ["Registration", String(device.vehiclePlate ?? device.plateNumber ?? "") || "—"],
                ["Name", String(device.name ?? "") || "—"],
                ["IMEI", String(device.imei ?? "") || "—"],
                ["Device type", String(device.deviceType ?? "") || "—"],
                ["Model", String(device.model ?? "") || "—"],
                ["SIM card", sim || "—"],
                ["Carrier", cleanCarrier(device.mobileCarrier) || "—"],
                ["Account", String(device.organisationName ?? "") || "—"],
              ])}
              <Link className="st-vdetails-link" href={`/app/devices/${encodeURIComponent(String(device.id))}`}>Open device page ↗</Link>
            </div>
          )}
          {tab === "alerts" &&
            (loading ? (
              <p className="st-vdetails-muted">Loading alerts…</p>
            ) : latestAlerts.length ? (
              <ul className="st-vdetails-alerts">
                {latestAlerts.map((alert, index) => (
                  <li key={String(alert.id ?? index)}>
                    <FiAlertTriangle aria-hidden="true" />
                    <span>
                      <b>{alertLabel(alert.alertType ?? alert.type)}</b>
                      <small>{String(alert.message ?? alert.description ?? "")}</small>
                    </span>
                    <time>{new Date(alert.alertTime ?? alert.receivedAt ?? 0).toLocaleString([], { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" })}</time>
                  </li>
                ))}
                <li className="st-vdetails-more"><Link href="/app/alerts">See all alerts ↗</Link></li>
              </ul>
            ) : (
              <p className="st-vdetails-muted">No alerts for this vehicle.</p>
            ))}
        </div>
      </section>
      {commandsOpen && (
        <CommandsDialog
          deviceId={String(device.id)}
          deviceName={shortName(device)}
          canControlEngine={Boolean(onControl)}
          onClose={() => setCommandsOpen(false)}
        />
      )}
    </div>
  );
}




function VehicleStatusSummary({
  counts,
  active,
  onChange,
  mode,
}: {
  counts: StatusCounts;
  active: StatusFilterKey;
  onChange: (key: StatusFilterKey) => void;
  mode: StatusMode;
}) {
  const items = mode === "motion" ? STATUS_FILTERS.filter((item) => item.key !== "all") : CONNECTIVITY_FILTERS;
  return (
    <div className="st-fleet-filters" role="group" aria-label="Filter by status">
      {items.map((item) => (
        <button
          key={item.key}
          type="button"
          aria-pressed={active === item.key}
          data-empty={counts[item.key] === 0 ? "true" : undefined}
          aria-label={`${item.label}: ${counts[item.key]}`}
          onClick={() => onChange(active === item.key ? "all" : item.key)}
          style={{ "--status-color": item.color } as React.CSSProperties}
        >
          <span><i />{item.label}</span>
          <strong>{counts[item.key].toLocaleString()}</strong>
        </button>
      ))}
    </div>
  );
}

function LiveTabPanel({
  tab,
  rows,
  loading,
  devices,
  selectedDeviceId,
  notificationPreset = { filter: "all", revision: 0 },
}: {
  tab: string;
  rows: LiveTabRow[];
  loading: boolean;
  devices: DeviceRow[];
  selectedDeviceId?: string | null;
  notificationPreset?: { filter: string; revision: number };
}) {
  if (tab === "History") {
    return (
      <HistoryPanel devices={devices} selectedDeviceId={selectedDeviceId} />
    );
  }

  if (loading && tab !== "Notifications") {
    return (
      <div className="st-zone-list" aria-busy="true" aria-label={`Loading ${tab.toLowerCase()}`}>
        {[0, 1, 2].map((item) => <div key={item} className="st-zone-skeleton" />)}
      </div>
    );
  }

  if (tab === "Notifications") {
    return (
      <NotificationsTable
        key={notificationPreset.revision}
        rows={rows}
        devices={devices}
        initialFilter={notificationPreset.filter}
      />
    );
  }

  const isPlaces = tab === "Landmark";
  if (rows.length === 0) {
    return (
      <div className="st-zone-empty">
        <FiMapPin aria-hidden="true" />
        <strong>{isPlaces ? "No points of interest yet" : "No geofences yet"}</strong>
        <p>{isPlaces ? "Save depots, customers and fuel stations to see visits and arrivals." : "Draw zones around depots, sites or routes to get entry and exit alerts."}</p>
        <Link className="st-button st-primary st-small" href={isPlaces ? "/app/control/pois" : "/app/geofences"}>{isPlaces ? "Add a place" : "Create a geofence"}</Link>
      </div>
    );
  }

  return (
    <div className="st-zone-list">
      <p className="st-zone-count">{rows.length} {isPlaces ? (rows.length === 1 ? "place" : "places") : (rows.length === 1 ? "geofence" : "geofences")}</p>
      {rows.map((row) => {
        const shape = String(fieldText(row.geofenceType, isPlaces ? "Place" : "Zone")).toLowerCase();
        const radius = row.radiusM != null ? Number(row.radiusM) : null;
        return (
          <article key={row.id} className="st-zone-row">
            <span className="st-zone-icon" aria-hidden="true">{isPlaces ? <FiMapPin /> : <FiNavigation />}</span>
            <div>
              <strong>{fieldText(row.name, tab)}</strong>
              <small>{[shape.charAt(0).toUpperCase() + shape.slice(1), radius != null ? (radius >= 1000 ? `${(radius / 1000).toFixed(1)} km radius` : `${Math.round(radius)} m radius`) : null, row.category ? String(row.category) : null].filter(Boolean).join(" · ")}</small>
            </div>
            <span className={`st-zone-state${row.active ? " is-on" : ""}`}>{row.active ? "Active" : "Off"}</span>
          </article>
        );
      })}
      <Link className="st-zone-manage" href={isPlaces ? "/app/control/pois" : "/app/geofences"}>Manage {isPlaces ? "places" : "geofences"} ↗</Link>
    </div>
  );
}

function HistoryPanel({
  devices,
  selectedDeviceId,
}: {
  devices: DeviceRow[];
  selectedDeviceId?: string | null;
}) {
  const router = useRouter();
  const todayStart = useMemo(() => {
    const date = new Date();
    date.setHours(0, 0, 0, 0);
    return localDateTime(date);
  }, []);
  const todayEnd = useMemo(() => localDateTime(new Date()), []);
  const [selection, setSelection] = useState({ source: selectedDeviceId, id: selectedDeviceId ?? "" });
  if (selection.source !== selectedDeviceId) {
    setSelection({ source: selectedDeviceId, id: selectedDeviceId ?? "" });
  }
  const deviceId = selection.id || String(devices[0]?.id ?? "");
  const setDeviceId = (id: string) => setSelection({ source: selectedDeviceId, id });
  const [period, setPeriod] = useState("today");
  const [from, setFrom] = useState(todayStart);
  const [to, setTo] = useState(todayEnd);
  const [stopFilter, setStopFilter] = useState("all");
  const [downloadsOpen, setDownloadsOpen] = useState(false);

  function changePeriod(value: string) {
    setPeriod(value);
    const end = new Date();
    const start = new Date();
    if (value === "today") start.setHours(0, 0, 0, 0);
    if (value === "yesterday") {
      start.setDate(start.getDate() - 1);
      start.setHours(0, 0, 0, 0);
      end.setDate(end.getDate() - 1);
      end.setHours(23, 59, 59, 999);
    }
    if (value === "six-hours")
      start.setTime(end.getTime() - 6 * 60 * 60 * 1000);
    if (value === "day") start.setTime(end.getTime() - 24 * 60 * 60 * 1000);
    if (value === "week") start.setTime(end.getTime() - 7 * 24 * 60 * 60 * 1000);
    if (value !== "custom") {
      setFrom(localDateTime(start));
      setTo(localDateTime(end));
    }
  }

  // The replay player (route, numbered stops, drives and stops timeline, play / pause, seek and speed) lives on
  // History; the live map opens it for the chosen vehicle and period and starts playing.
  function playHistory() {
    if (!deviceId || !from || !to) return;
    const params = playbackParams(deviceId, from, to);
    params.set("autoplay", "1");
    if (stopFilter !== "all") params.set("movement", stopFilter);
    router.push(`/app/history?${params}`);
  }

  function exportHistory() {
    setDownloadsOpen((open) => !open);
  }

  return (
    <div className="space-y-3">
      <HistorySearch
        deviceId={deviceId}
        onDevice={setDeviceId}
        period={period}
        onPeriod={changePeriod}
        from={from}
        to={to}
        onFrom={(value) => {
          setFrom(value);
          setPeriod("custom");
        }}
        onTo={(value) => {
          setTo(value);
          setPeriod("custom");
        }}
        movement={stopFilter}
        onMovement={setStopFilter}
        loading={false}
        hasResults={Boolean(deviceId && from && to)}
        searchLabel="Play route"
        onSearch={playHistory}
        onExport={exportHistory}
      />
      {downloadsOpen && deviceId && from && to && <RouteDownloads deviceId={deviceId} from={from} to={to} onClose={() => setDownloadsOpen(false)} />}

    </div>
  );
}

function localDateTime(date: Date) {
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 16);
}

function playbackParams(deviceId: string, from: string, to: string) {
  return new URLSearchParams({
    deviceId,
    from: new Date(from).toISOString(),
    to: new Date(to).toISOString(),
  });
}



function NotificationsTable({
  rows,
  devices,
  initialFilter = "all",
}: {
  rows: LiveTabRow[];
  devices: DeviceRow[];
  initialFilter?: string;
}) {
  const [search, setSearch] = useState("");
  const [eventFilter, setEventFilter] = useState(initialFilter);

  const deviceNames = useMemo(() => {
    const names: Record<string, string> = {};
    devices.forEach((device) => {
      names[String(device.id)] = shortName(device);
    });
    return names;
  }, [devices]);

  const eventTypes = useMemo(
    () =>
      Array.from(
        new Set(
          rows.map((row) => compactAlertType(row.alertType)).filter(Boolean),
        ),
      ).sort(),
    [rows],
  );

  const filteredRows = useMemo(() => {
    const query = search.trim().toLowerCase();
    return rows.filter((row) => {
      const objectName = fieldText(
        row.deviceName,
        row.vehicleName,
        row.objectName,
        deviceNames[String(row.deviceId)],
        row.imei,
        row.deviceId,
      );
      const event = compactAlertType(row.alertType);
      const matchesEvent =
        eventFilter === "all" ||
        event === eventFilter ||
        (eventFilter === "emergency" &&
          ["sos", "panic"].includes(event.toLowerCase()));
      if (!matchesEvent) return false;
      if (!query) return true;
      return [objectName, event, row.message, row.severity]
        .filter(Boolean)
        .join(" ")
        .toLowerCase()
        .includes(query);
    });
  }, [deviceNames, eventFilter, rows, search]);

  return (
    <div className="st-live-alerts">
      <div className="st-live-alerts-filters">
        <label className="st-search">
          <FiSearch size={15} aria-hidden="true" />
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search vehicle or event"
            aria-label="Search alerts"
          />
        </label>
        <select
          className="st-input"
          value={eventFilter}
          onChange={(e) => setEventFilter(e.target.value)}
          aria-label="Event type"
        >
          <option value="all">All events</option>
          <option value="emergency">SOS / Panic</option>
          {eventTypes.map((event) => (
            <option key={event} value={event}>
              {alertLabel(event)}
            </option>
          ))}
        </select>
      </div>
      <p className="st-live-alerts-count">
        {filteredRows.length === rows.length ? `${rows.length} recent` : `${filteredRows.length} of ${rows.length}`}
      </p>
      {filteredRows.length === 0 ? (
        <p className="st-live-alerts-empty">No alerts match this filter.</p>
      ) : (
        <ul className="st-live-alerts-list">
          {filteredRows.map((row, index) => {
            const objectName = fieldText(
              row.deviceName,
              row.vehicleName,
              row.objectName,
              deviceNames[String(row.deviceId)],
              row.imei,
              row.deviceId,
            );
            const message = String(row.message ?? "").trim();
            return (
              <li key={row.id ?? `${row.deviceId}-${row.alertTime}-${index}`}>
                <FiAlertTriangle aria-hidden="true" />
                <span>
                  <b>{alertLabel(row.alertType)}</b>
                  <small>{objectName}{message ? ` · ${message}` : ""}</small>
                </span>
                <time dateTime={String(row.alertTime ?? row.receivedAt ?? "")}>
                  {formatNotificationTime(row.alertTime ?? row.receivedAt)}
                </time>
              </li>
            );
          })}
        </ul>
      )}
      <Link className="st-live-alerts-more" href="/app/alerts">Open all alerts ↗</Link>
    </div>
  );
}

/**
 * Fuel line for a vehicle row. The server only sends fuel for vehicles whose licence includes fuel, so a vehicle
 * without a fuel licence, or with no tank set up, shows no fuel line at all.
 */
function vehicleFuelText(fuel?: DeviceRow): string | null {
  if (!fuel || fuel.state === "NOT_CONFIGURED" || fuel.state === "UNLICENSED") return null;
  if (fuel.complete === false) return "Fuel unavailable · incomplete tank readings";
  const parts: string[] = [];
  if (fuel.fuelLiters != null) parts.push(`${Number(fuel.fuelLiters).toFixed(1)} L`);
  if (fuel.tankCapacityLiters != null) parts.push(`of ${Number(fuel.tankCapacityLiters).toFixed(0)} L`);
  if (fuel.fuelLevelPct != null) parts.push(`${Number(fuel.fuelLevelPct).toFixed(0)}%`);
  return (parts.join(" · ") || "Fuel unavailable") + (fuel.stale ? " · stale" : "");
}
/** The same reading shortened for the card's fuel chip; the full text is its tooltip. */
function vehicleFuelShort(fuel?: DeviceRow): string {
  if (!fuel || fuel.complete === false) return "—";
  if (fuel.fuelLevelPct != null) return `${Number(fuel.fuelLevelPct).toFixed(0)}%`;
  if (fuel.fuelLiters != null) return `${Number(fuel.fuelLiters).toFixed(0)} L`;
  return "—";
}
/** Camera line: only vehicles whose licence includes video and that have a camera assigned. */
function vehicleCameraText(camera?: DeviceRow): string | null {
  if (!camera) return null;
  const status = String(camera.status ?? "").trim();
  return `Camera${status ? ` · ${status[0].toUpperCase()}${status.slice(1).toLowerCase()}` : ""}`;
}
type FleetRowProps = {
  id: string;
  name: string;
  status: string;
  timeText: string;
  location: string;
  /** The vehicle is not reporting, so every tile is its last known value. */
  lastKnown: boolean;
  ignition: string | null;
  speedText: string | null;
  powerLabel: string | null;
  powerText: string | null;
  powerTitle: string | null;
  powerTone: string | null;
  odometerText: string | null;
  satellitesText: string | null;
  fuelText: string | null;
  fuelShort: string;
  cameraText: string | null;
  trackerCount: number;
  selected: boolean;
  pinned: boolean;
  canTrips: boolean;
  onSelect: (id: string) => void;
  onTogglePin: (id: string) => void;
  onShare: (id: string) => void;
  onTrips: (id: string) => void;
  onDetails: (id: string) => void;
  onVideo: (id: string) => void;
};
/** Only primitives plus stable callbacks, so a card re-renders only when what it shows changes. */
const FleetRow = memo(function FleetRow({ id, name, status, timeText, location, lastKnown, ignition, speedText, powerLabel, powerText, powerTitle, powerTone, odometerText, satellitesText, fuelText, fuelShort, cameraText, trackerCount, selected, pinned, canTrips, onSelect, onTogglePin, onShare, onTrips, onDetails, onVideo }: FleetRowProps) {
  const act = (run: (id: string) => void) => (event: React.MouseEvent) => {
    event.stopPropagation();
    run(id);
  };
  // Ignition and speed always show; the rest only when this vehicle has them. Four fit the card, most useful first.
  const chips: { label: string; value: string; title?: string; tone?: string }[] = [
    { label: "Ignition", value: ignition ?? "—", tone: ignition === "On" && !lastKnown ? "good" : undefined },
    { label: "Speed", value: speedText ?? "—" },
  ];
  if (powerLabel && powerText) chips.push({ label: powerLabel, value: powerText, title: powerTitle ?? undefined, tone: powerTone ?? undefined });
  if (fuelText) chips.push({ label: "Fuel", value: fuelShort, title: fuelText });
  if (cameraText) chips.push({ label: "Camera", value: cameraText.replace(/^Camera( · )?/, "") || "Fitted", title: cameraText });
  if (odometerText) chips.push({ label: "Odometer", value: odometerText });
  if (satellitesText) chips.push({ label: "Satellites", value: satellitesText });
  return (
    <article
      className={`st-fleet-card${selected ? " is-selected" : ""}`}
      tabIndex={0}
      role="button"
      aria-label={`Select ${name}`}
      onClick={() => onSelect(id)}
      onKeyDown={(event) => {
        if (event.target === event.currentTarget && ["Enter", " "].includes(event.key)) {
          event.preventDefault();
          onSelect(id);
        }
      }}
    >
      <div className="st-fleet-card-top">
        <strong title={name}>{name}</strong>
        {trackerCount > 1 && (
          <span className="st-tracker-count" title={`${trackerCount} trackers`}>
            {trackerCount}
          </span>
        )}
        <button type="button" className={`st-pin${pinned ? " is-pinned" : ""}`} aria-label={`${pinned ? "Unpin" : "Pin"} ${name}`} title={pinned ? "Unpin" : "Pin to top"} onClick={act(onTogglePin)}>
          <FiBookmark size={13} />
        </button>
        <span className="st-fleet-card-actions">
          <button type="button" aria-label={`Share ${name}`} title="Share location" onClick={act(onShare)}><FiShare2 /></button>
          <button type="button" aria-label={`Trips of ${name}`} title={canTrips ? "Recorded trips" : "History is not enabled for your role or account"} disabled={!canTrips} onClick={act(onTrips)}><FiActivity /></button>
          {cameraText && <button type="button" aria-label={`Live video of ${name}`} title="Live video" onClick={act(onVideo)}><FiCamera /></button>}
          <button type="button" aria-label={`Details of ${name}`} title="Vehicle details" onClick={act(onDetails)}><FiInfo /></button>
        </span>
      </div>
      <div className="st-fleet-card-state" data-status={status}>
        <b>{status[0].toUpperCase() + status.slice(1)}</b>
        <span>{timeText}</span>
      </div>
      <div className="st-fleet-card-place" title={location}>
        <FiMapPin aria-hidden="true" />
        <span>{location}</span>
      </div>
      <div className="st-fleet-card-stats" data-last-known={lastKnown || undefined}>
        {chips.slice(0, 4).map((chip) => (
          <span key={chip.label} className="st-fleet-chip" title={lastKnown ? `Last known. ${chip.title ?? chip.label}` : chip.title} data-tone={chip.tone}>
            <b>{chip.value}</b>
            <small>{chip.label}</small>
          </span>
        ))}
      </div>
    </article>
  );
});

export default function AllVehiclesPage() {
  const { scope, account } = useWorkspace();
  return <FleetPage key={JSON.stringify([account.id, account.roles, account.moduleAccess, scope])} />;
}

function FleetPage() {
  const [allDevices, setDevices] = useState<DeviceRow[]>([]);
  const { scope, account } = useWorkspace();
  const params = useSearchParams();
  const devices = useMemo(
    () =>
      allDevices.filter(
        (device) =>
          scope === null || scope.includes(String(device.organisationId)),
      ),
    [allDevices, scope],
  );
  const [telemetry, setTelemetry] = useState<Record<string, DeviceRow>>({});
  const [fuelByVehicle, setFuelByVehicle] = useState<Record<string, DeviceRow>>(
    {},
  );
  const [dashcamByVehicle, setDashcamByVehicle] = useState<
    Record<string, DeviceRow>
  >({});
  const [addresses, setAddresses] = useState<Record<string, string>>({});
  const [hoveredVehicleId, setHoveredVehicleId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [mapError, setMapError] = useState("");
  const [selected, setSelected] = useState<string | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const [streamDevice, setStreamDevice] = useState<{
    id: string;
    name: string;
  } | null>(null);
  const [detailsDeviceId, setDetailsDeviceId] = useState<string | null>(null);
  const [mapStyle, setMapStyle] = useState("hybrid");
  const [vehiclePanelOpen, setVehiclePanelOpen] = useState(true);
  // Phones: the fleet list is a bottom sheet with three heights (peek, half, full); drag the handle or tap it.
  const [sheet, setSheet] = useState<"peek" | "half" | "full">("half");
  const sheetDrag = useRef<{ y: number; height: number; moved: boolean } | null>(null);
  function sheetDown(event: ReactPointerEvent<HTMLButtonElement>) {
    const panel = event.currentTarget.parentElement; if (!panel) return;
    event.currentTarget.setPointerCapture(event.pointerId);
    sheetDrag.current = { y: event.clientY, height: panel.getBoundingClientRect().height, moved: false };
    panel.classList.add("is-dragging");
  }
  function sheetMove(event: ReactPointerEvent<HTMLButtonElement>) {
    const drag = sheetDrag.current, panel = event.currentTarget.parentElement; if (!drag || !panel) return;
    const delta = drag.y - event.clientY; if (Math.abs(delta) > 6) drag.moved = true;
    const limit = (panel.offsetParent as HTMLElement | null)?.clientHeight ?? window.innerHeight;
    panel.style.height = `${Math.min(limit - 16, Math.max(64, drag.height + delta))}px`;
  }
  function sheetUp(event: ReactPointerEvent<HTMLButtonElement>) {
    const drag = sheetDrag.current, panel = event.currentTarget.parentElement; sheetDrag.current = null; if (!drag || !panel) return;
    panel.classList.remove("is-dragging");
    if (!drag.moved) { panel.style.height = ""; setSheet((value) => (value === "peek" ? "half" : value === "half" ? "full" : "peek")); return; }
    const limit = (panel.offsetParent as HTMLElement | null)?.clientHeight ?? window.innerHeight;
    const share = panel.getBoundingClientRect().height / limit;
    panel.style.height = "";
    setSheet(share < 0.3 ? "peek" : share < 0.7 ? "half" : "full");
  }
  const [pins, setPins] = useState<string[]>([]);
  const [fleetSort, setFleetSort] = useState("updated");
  const [sharing, setSharing] = useState<DeviceRow | null>(null);
  useEffect(() => {
    const timer = setTimeout(() => { try { const stored = JSON.parse(localStorage.getItem(`st-map-pins:${account.id}`) ?? "[]"); if (Array.isArray(stored)) setPins(stored.filter((id): id is string => typeof id === "string")); } catch { /* Browser preferences are optional. */ } }, 0);
    return () => clearTimeout(timer);
  }, [account.id]);
  const [fuelOpen, setFuelOpen] = useState(false);
  const [activeStatus, setActiveStatus] = useState<StatusFilterKey>("all");
  const [statusMode, setStatusMode] = useState<StatusMode>("motion");
  const [fleetCounts, setFleetCounts] = useState<{ key: string; counts: StatusCounts } | null>(null);
  useEffect(() => {
    const id = params.get("vehicle"),
      status = params.get("status");
    const timer = setTimeout(() => {
      if (id) setSelected(id);
      if (status && ["moving", "idle", "stopped", "inactive"].includes(status))
        setActiveStatus(
          status === "inactive"
            ? "offline"
            : (status as "moving" | "idle" | "stopped"),
        );
    }, 0);
    return () => clearTimeout(timer);
  }, [params]);
  const [activePanelTab, setActivePanelTab] = useState("Objects");
  const [optionsOpen, setOptionsOpen] = useState(false);
  const optionsButton = useRef<HTMLButtonElement | null>(null);
  const closeOptions = useCallback(() => {
    setOptionsOpen(false);
    // The button is hidden while the options are open, so focus returns once it is back.
    window.setTimeout(() => optionsButton.current?.focus(), 0);
  }, []);
  const tools = useLiveMapTools({ vehicles: devices as { id: string; name?: string; vehiclePlate?: string }[], fixes: telemetry, selected, onSelect: setSelected, requestedZone: params.get("geofence"), requestedPlace: params.get("place") , panel: activePanelTab === "Geofence" ? "zones" : activePanelTab === "Landmark" ? "places" : null, openPanel: (target) => { setActivePanelTab(target === "zones" ? "Geofence" : "Landmark"); setFuelOpen(false); setOptionsOpen(false); } });
  const drawerOpen = activePanelTab !== "Objects" || fuelOpen;
  // Drawing zones needs room, so on laptop screens the fleet column folds away while a zone panel is open; other
  // panels fold it only on small windows. It comes back when the panel closes, unless the user reopened it meanwhile.
  const foldBelow = activePanelTab === "Geofence" || activePanelTab === "Landmark" ? 1600 : 1240;
  const autoFolded = useRef(false);
  useEffect(() => {
    const timer = setTimeout(() => {
      const crowded = drawerOpen && window.innerWidth < foldBelow;
      if (crowded && vehiclePanelOpen && !autoFolded.current) { autoFolded.current = true; setVehiclePanelOpen(false); }
      else if (!drawerOpen && autoFolded.current) { autoFolded.current = false; setVehiclePanelOpen(true); }
    }, 0);
    return () => clearTimeout(timer);
  }, [drawerOpen, foldBelow, vehiclePanelOpen]);
  const [vehicleSearch, setVehicleSearch] = useState("");
  const [serverSearch, setServerSearch] = useState("");
  // One continuous list: batches of 100 are appended as the user scrolls; refresh reloads every batch shown.
  const [batchState, setBatchState] = useState<{ key: string; count: number }>({ key: "", count: 1 });
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const request = useRef<AbortController | null>(null);
  const inFlight = useRef(false);
  const listEnd = useRef<HTMLDivElement | null>(null);
  const focusedDevice = params.get("vehicle");
  const scopeKey = JSON.stringify(scope);
  const fleetReadKey = scopedReadKey(account, scope, "/api/live-tracking");
  // Batches reset whenever the account scope changes; a status filter needs the whole fleet loaded.
  const batches = batchState.key === scopeKey ? batchState.count : 1;
  const loadAll = activeStatus !== "all" || tools.nearbyActive || fleetSort !== "updated";
  useEffect(() => {
    // Load the next batch when the end of the list scrolls into view.
    const marker = listEnd.current;
    if (!marker || !nextCursor) return;
    const observer = new IntersectionObserver((entries) => {
      if (inFlight.current || loadAll) return;
      if (entries.some((entry) => entry.isIntersecting)) setBatchState((current) => ({ key: scopeKey, count: (current.key === scopeKey ? current.count : 1) + 1 }));
    }, { rootMargin: "200px" });
    observer.observe(marker);
    return () => observer.disconnect();
  }, [nextCursor, loading, scopeKey, loadAll]);
  useEffect(() => {
    const timer = setTimeout(() => { setServerSearch(vehicleSearch.trim()); setBatchState({ key: "", count: 1 }); }, 250);
    return () => clearTimeout(timer);
  }, [vehicleSearch]);
  const tabKey = JSON.stringify([scopeKey, selected, activePanelTab]);
  const [tabResult, setTabResult] = useState<{ key: string; rows: LiveTabRow[]; loading: boolean } | null>(null);
  const hasRemoteTab = !["Objects", "History", "Trips"].includes(activePanelTab);
  const tabRows = tabResult?.key === tabKey ? tabResult.rows : [];
  const tabLoading = hasRemoteTab && (tabResult?.key !== tabKey || tabResult.loading);
  const [notificationPreset] = useState({
    filter: "all",
    revision: 0,
  });
  useEffect(() => {
    const close = (event: KeyboardEvent) => {
      if (
        event.key !== "Escape" ||
        event.defaultPrevented ||
        detailsDeviceId ||
        streamDevice
      )
        return;
      if (optionsOpen) {
        event.preventDefault();
        closeOptions();
      } else if (fuelOpen || activePanelTab !== "Objects") {
        event.preventDefault();
        setFuelOpen(false);
        setActivePanelTab("Objects");
      }
    };
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [fuelOpen, activePanelTab, optionsOpen, closeOptions, detailsDeviceId, streamDevice]);

  const notify = (msg: string) => setToast(msg);

  const canControl = canManageDevices(account);
  const [control, setControl] = useState<{ device: DeviceRow; action: "immobilise" | "mobilise"; key: string } | null>(null);
  const [controlPassword, setControlPassword] = useState("");
  const [controlBusy, setControlBusy] = useState(false);
  const [controlError, setControlError] = useState("");
  const handleAssetControl = useCallback(
    (device: DeviceRow, action: "immobilise" | "mobilise") => {
      // One idempotency key per user action; retries from the dialog reuse it.
      setControl({ device, action, key: crypto.randomUUID() });
      setControlPassword("");
      setControlError("");
    },
    [],
  );
  const closeControl = () => { if (controlBusy) return; setControl(null); setControlPassword(""); setControlError(""); };
  async function submitControl() {
    if (!control || controlBusy) return;
    const { device, action, key } = control;
    const verb = action === "immobilise" ? "immobilise" : "restore";
    if (!controlPassword) { setControlError("Enter your password to continue."); return; }
    setControlBusy(true);
    setControlError("");
    try {
      const reauth = await fetch("/api/auth/reauth", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ password: controlPassword, deviceId: String(device.id), action: action.toUpperCase() }),
      });
      if (await redirectIfUnauthorized(reauth)) return;
      const confirmation = (await reauth.json().catch(() => null)) as { token?: string; message?: string } | null;
      if (!reauth.ok || !confirmation?.token) {
        setControlError(confirmation?.message ?? "Your password could not be confirmed.");
        return;
      }
      const response = await fetch(`/api/devices/${encodeURIComponent(device.id)}/control`, {
        method: "POST",
        headers: { "content-type": "application/json", "Idempotency-Key": key, "X-Reauth-Token": confirmation.token },
        body: JSON.stringify({ action }),
      });
      if (await redirectIfUnauthorized(response)) return;
      const result = (await response.json().catch(() => null)) as { message?: string } | null;
      if (!response.ok) {
        setControlError(result?.message ?? `Could not ${verb} this asset.`);
        return;
      }
      setControl(null);
      setControlPassword("");
      notify(result?.message ?? `${verb[0].toUpperCase()}${verb.slice(1)} command sent`);
    } catch {
      setControlError("The command could not be sent. Try again.");
    } finally {
      setControlBusy(false);
    }
  }

  const load = useCallback(async (showSpinner = false) => {
    lastFullLoad.current = Date.now();
    if (!showSpinner && inFlight.current) return;
    inFlight.current = true;
    request.current?.abort();
    const controller = new AbortController();request.current = controller;
    if (showSpinner && liveIds.current.size === 0) setLoading(true);
    try {
      const selectedScope = JSON.parse(scopeKey) as string[] | null;
      if (selectedScope?.length === 0) { setDevices([]); setTelemetry({}); setFuelByVehicle({}); setDashcamByVehicle({}); setNextCursor(null); return; }
      const allDevices: DeviceRow[] = [];
      let cursor: string | null = null, focused: DeviceRow | null = null;
      const snapshotKey = `st-live-fleet:${fleetReadKey}`;
      const publish = () => {
        if (focused && !allDevices.some((row) => row.id === focused!.id)) allDevices.push(focused);
        setNextCursor(cursor);
        setLoading(false);
        const list = allDevices.filter(
          (device) =>
            String(device.deviceType ?? "").toLowerCase() !== "fuel sensor",
        );
        setDevices(list);
        setSelected((prev) => {
          if (prev && list.some((d) => d.id === prev)) return prev;
          if (focusedDevice && list.some((d) => d.id === focusedDevice)) return focusedDevice;
          return null;
        });

        const liveRows = allDevices;
        const telemMap: Record<string, DeviceRow | null> = {};
        const fuelMap: Record<string, DeviceRow> = {};
        const dashcamMap: Record<string, DeviceRow> = {};
        liveRows.forEach((row) => {
          if (row.latestTelemetry)
            telemMap[String(row.id)] = row.latestTelemetry;
          if (row.latestFuel) fuelMap[String(row.id)] = row.latestFuel;
          if (row.dashcam) dashcamMap[String(row.id)] = row.dashcam;
        });
        setFuelByVehicle(fuelMap);
        setDashcamByVehicle(dashcamMap);
        setMapError("");
        setTelemetry((prev) => {
          const next: Record<string, DeviceRow> = {};
          Object.entries(telemMap).forEach(([deviceId, value]) => {
            const merged = mergeTelemetry(prev[deviceId], value);
            if (merged) next[deviceId] = merged;
          });
          return next;
        });
      };
      // First paint: the last fleet seen in this browser session, refreshed in place by the request below, so the
      // panel and markers never collapse to "Loading" and zero counts while the network answers.
      if (showSpinner && liveIds.current.size === 0) {
        try {
          const cached = JSON.parse(sessionStorage.getItem(snapshotKey) ?? "null") as DeviceRow[] | null;
          if (Array.isArray(cached) && cached.length) { allDevices.push(...cached); publish(); allDevices.length = 0; }
        } catch { /* The snapshot is a convenience. */ }
      }
      for (let batch = 0; batch < (loadAll ? 50 : batches); batch++) {
        const query = new URLSearchParams({ tab: "objects-page", limit: "100", search: serverSearch });
        if (cursor) query.set("after", cursor);
        if (focusedDevice) query.set("deviceId", focusedDevice);
        selectedScope?.forEach((id) => query.append("organisationId", id));
        const url = `/api/live-tracking?${query}`;
        const page = await scopedJsonRead<{ content: DeviceRow[]; focused?: DeviceRow; hasMore: boolean; nextCursor: string | null }>(url, fleetReadKey + url, controller.signal);
        if (controller.signal.aborted) return;
        (page?.content ?? []).forEach((row: DeviceRow) => { if (!allDevices.some((seen) => seen.id === row.id)) allDevices.push(row); });
        focused = focused ?? page?.focused ?? null;
        cursor = page?.hasMore ? page.nextCursor : null;
        publish();
        if (batch === 0 && !serverSearch && !focusedDevice) {
          try { sessionStorage.setItem(snapshotKey, JSON.stringify(allDevices.slice(0, 300))); } catch { /* Storage may be full or blocked. */ }
        }
        if (!cursor) break;
      }
    } catch (cause) {
      if (controller.signal.aborted) return;
      // A shared read cancelled under us (another screen cleared the cache) is not a failure: read again quietly.
      if ((cause as Error)?.name === "AbortError") { window.setTimeout(() => { if (request.current === controller) void load(); }, 1200); return; }
      setMapError(cause instanceof Error ? cause.message : "The live fleet could not be refreshed.");
    } finally {
      if (request.current === controller) inFlight.current = false;
      if (!controller.signal.aborted) setLoading(false);
    }
  }, [scopeKey, fleetReadKey, batches, loadAll, serverSearch, focusedDevice]);

  useEffect(() => {
    const initial = window.setTimeout(() => { void load(true); }, 0);
    return () => { window.clearTimeout(initial); request.current?.abort(); };
  }, [load]);

  // Full refreshes back up the live stream: every 5 s while it is down, every 30 s while it is live, never while
  // the tab is hidden. (Reloading every batch every 5 s on top of the stream was the main live-map load.)
  const socketLive = useRef(false);
  const lastFullLoad = useRef(0);
  useEffect(() => {
    const interval = setInterval(() => {
      if (document.hidden) return;
      if (socketLive.current && Date.now() - lastFullLoad.current < 30000) return;
      lastFullLoad.current = Date.now();
      void load(false);
    }, 5000);
    const onVisible = () => { if (!document.hidden && Date.now() - lastFullLoad.current > 10000) { lastFullLoad.current = Date.now(); void load(false); } };
    document.addEventListener("visibilitychange", onVisible);
    return () => { clearInterval(interval); document.removeEventListener("visibilitychange", onVisible); };
  }, [load]);

  // The socket stays open for the page's lifetime; membership is read from a ref, so refreshing the list never
  // reconnects it. Messages are applied in one state update per 250 ms instead of one render per message.
  const liveIds = useRef<Set<string>>(new Set());
  useEffect(() => { liveIds.current = new Set(devices.map((d) => String(d.id))); }, [devices]);
  const hasDevices = devices.length > 0;

  useEffect(() => {
    if (
      !hasDevices ||
      process.env.NEXT_PUBLIC_LIVE_WEBSOCKET_ENABLED === "false"
    )
      return;
    let closed = false;
    let reconnectId: number | null = null;
    let socket: WebSocket | null = null;
    let flushId: number | null = null;
    const pending = new Map<string, DeviceRow>();
    const flush = () => {
      flushId = null;
      if (!pending.size) return;
      const batch = new Map(pending);
      pending.clear();
      setTelemetry((prev) => {
        const next = { ...prev };
        batch.forEach((payload, deviceId) => { next[deviceId] = mergeTelemetry(prev[deviceId], payload) ?? payload; });
        return next;
      });
    };

    function connect() {
      if (closed) return;
      let stompBuffer = "";
      let subscribed = false;
      let telemetryTopics: string[] = [];
      try {
        socket = new WebSocket(telemetrySocketUrl());
      } catch {
        reconnectId = window.setTimeout(connect, 5000);
        return;
      }

      socket.onopen = async () => {
        try {
          const { ticket, topics } = await realtimeSession();
          telemetryTopics = topics.telemetry;
          if (!closed && socket?.readyState === WebSocket.OPEN)
            socket.send(`CONNECT\naccept-version:1.2\nheart-beat:0,0\nauthorization:Bearer ${ticket}\n\n\0`);
        } catch { socket?.close(); }
      };
      socket.onmessage = (event) => {
        stompBuffer += String(event.data);
        if (!subscribed && stompBuffer.includes("CONNECTED")) {
          subscribed = true;
          socketLive.current = true;
          // Root receives the fleet-wide topic; everyone else only their readable account topics.
          subscribeFrames("sub-live-telemetry", telemetryTopics).forEach((frame) => socket?.send(frame));
        }
        parseStompBodies(stompBuffer).forEach((payload) => {
          const deviceId = String(payload.deviceId ?? "");
          if (!liveIds.current.has(deviceId)) return;
          pending.set(deviceId, mergeTelemetry(pending.get(deviceId), payload) ?? payload);
        });
        if (pending.size && flushId === null) flushId = window.setTimeout(flush, 250);
        if (stompBuffer.includes("\0")) stompBuffer = "";
      };
      socket.onclose = () => {
        socketLive.current = false;
        if (!closed) reconnectId = window.setTimeout(connect, 5000);
      };
      socket.onerror = () => {
        socket?.close();
      };
    }

    connect();
    return () => {
      closed = true;
      socketLive.current = false;
      if (reconnectId !== null) window.clearTimeout(reconnectId);
      if (flushId !== null) window.clearTimeout(flushId);
      socket?.close();
    };
  }, [hasDevices]);

  useEffect(() => {
    if (["Objects", "History", "Trips"].includes(activePanelTab)) return;
    const controller = new AbortController();
    let inFlight = false;
    const loadTab = async () => {
      if (inFlight || controller.signal.aborted) return;
      inFlight = true;
      try {
        const scopeIds = JSON.parse(scopeKey) as string[] | null;
        if (scopeIds?.length === 0) {
          setTabResult({ key: tabKey, rows: [], loading: false });
          return;
        }
        const params = new URLSearchParams({ tab: activePanelTab.toLowerCase(), limit: "50" });
        if (selected) params.set("deviceId", selected);
        scopeIds?.forEach((id) => params.append("organisationId", id));
        const res = await fetch(`/api/live-tracking?${params}`, { cache: "no-store", signal: controller.signal });
        const data = res.ok ? await res.json() : [];
        if (!controller.signal.aborted) setTabResult({ key: tabKey, rows: Array.isArray(data) ? data : [], loading: false });
      } catch {
        if (!controller.signal.aborted) setTabResult({ key: tabKey, rows: [], loading: false });
      } finally { inFlight = false; }
    };
    const initial = window.setTimeout(() => { void loadTab(); }, 0);
    const interval = window.setInterval(() => { void loadTab(); }, 10000);
    return () => { controller.abort(); window.clearTimeout(initial); window.clearInterval(interval); };
  }, [activePanelTab, selected, scopeKey, tabKey]);

  const handleShare = (e: React.MouseEvent, d: DeviceRow) => {
    e.stopPropagation();
    setSharing(d);
  };

  const copyCoordinates = (e: React.MouseEvent, telem: DeviceRow | null) => {
    e.stopPropagation();
    navigator.clipboard
      .writeText(coords(telem))
      .then(() => notify("Coordinates copied"));
  };

  const selectedDevice = selected
    ? (devices.find((d) => d.id === selected) ?? null)
    : null;
  const [trailEnabled,setTrailEnabled]=useState(true);
  const [trailResult,setTrailResult]=useState<{id:string;points:TracePoint[];error:string}|null>(null);
  useEffect(()=>{
    if(!selected||!trailEnabled||!canReadModule(account,"history"))return;
    let pending:AbortController|null=null;
    const load=async()=>{
      if(document.hidden||pending)return;
      const controller=new AbortController();pending=controller;
      const end=new Date(),start=new Date(end.getTime()-30*60000);
      const params=new URLSearchParams({deviceId:selected,from:start.toISOString(),to:end.toISOString(),limit:"1000"});scope?.forEach(id=>params.append("organisationId",id));
      try{const response=await fetch(`/api/playback?${params}`,{signal:controller.signal,cache:"no-store"});const body=await response.json();if(!response.ok)throw Error(body.message??"Live trail unavailable");if(!controller.signal.aborted)setTrailResult({id:selected,points:(body.points??[]).filter(validTracePoint),error:""});}
      catch(cause){if(!controller.signal.aborted)setTrailResult({id:selected,points:[],error:(cause as Error).message});}
      finally{if(pending===controller)pending=null;}
    };
    const initial=window.setTimeout(()=>void load(),0),timer=window.setInterval(()=>void load(),60000);
    return()=>{window.clearTimeout(initial);window.clearInterval(timer);pending?.abort();};
  },[selected,trailEnabled,account,scope]);
  const selectedTelemetry=selected?telemetry[selected]:null;
  const liveTrail=useMemo(()=>{
    if(!trailEnabled||!selected||!canReadModule(account,"history"))return {path:[] as [number,number][],breaks:[] as number[]};
    const rows=trailResult?.id===selected?[...trailResult.points]:[];
    const at=gpsTime(selectedTelemetry);
    if(at!=null&&Date.now()-at<=30*60000){const point={latitude:Number(selectedTelemetry?.latitude),longitude:Number(selectedTelemetry?.longitude),eventTime:new Date(at).toISOString(),speedKph:Number(selectedTelemetry?.speedKph??0)};if(validTracePoint(point))rows.push(point);}
    const byTime=new Map(rows.map(row=>[row.eventTime,row]));const points=[...byTime.values()].sort((a,b)=>Date.parse(a.eventTime)-Date.parse(b.eventTime)).slice(-1000);
    return {path:points.map(row=>[row.longitude,row.latitude] as [number,number]),breaks:traceGeometry(points).breaks};
  },[trailEnabled,selected,account,trailResult,selectedTelemetry]);
  const detailsDevice = detailsDeviceId
    ? (devices.find((d) => d.id === detailsDeviceId) ?? null)
    : null;

  const pageCounts = useMemo(() => {
    const counts: StatusCounts = {
      all: devices.length,
      moving: 0,
      idle: 0,
      stopped: 0,
      offline: 0,
      online: 0,
      disconnected: 0,
      never: 0,
    };
    devices.forEach((d) => {
      const point = telemetry[d.id] ?? null;
      counts[statKey(point)] += 1;
      counts[connectivityKey(point)] += 1;
    });
    return counts;
  }, [devices, telemetry]);
  // When the whole fleet is loaded, counts use exactly the rules that filter the rows, so a pill's number
  // always equals the rows it shows. Only while more batches remain do the server's fleet-wide totals apply.
  const fleetWide = fleetCounts?.key === scopeKey ? fleetCounts.counts : null;
  const statusCounts = nextCursor ? (fleetWide ?? pageCounts) : pageCounts;
  useEffect(() => {
    const controller = new AbortController();
    let inFlight = false;
    const loadCounts = async () => {
      if (inFlight) return;
      inFlight = true;
      try {
        const ids = JSON.parse(scopeKey) as string[] | null;
        if (ids?.length === 0) return;
        const query = new URLSearchParams();
        ids?.forEach((id) => query.append("organisationId", id));
        const response = await fetch(`/api/dashboard/snapshot?${query}`, { cache: "no-store", signal: controller.signal });
        if (!response.ok) return;
        const data = (await response.json().catch(() => null)) as { fleet?: FleetSnapshot } | null;
        const counts = data?.fleet ? snapshotCounts(data.fleet) : null;
        if (counts && !controller.signal.aborted) setFleetCounts({ key: scopeKey, counts });
      } catch {
        // Keep the page counts when the aggregate is unavailable.
      } finally {
        inFlight = false;
      }
    };
    const initial = window.setTimeout(() => { void loadCounts(); }, 0);
    const interval = window.setInterval(() => { void loadCounts(); }, 30000);
    return () => { controller.abort(); window.clearTimeout(initial); window.clearInterval(interval); };
  }, [scopeKey]);

  // While the pointer is over the list its order is frozen, so a row never moves under the cursor as live updates
  // arrive; the order catches up when the pointer leaves.
  const [frozenOrder, setFrozenOrder] = useState<Map<string, number> | null>(null);
  const visibleDevices = useMemo(() => {
    const query = vehicleSearch.trim().toLowerCase();
    return devices
      .filter((d) => {
        const telem = telemetry[d.id] ?? null;
        if (!statusMatches(telem, activeStatus)) return false;
        if (!query) return true;
        const haystack = [
          d.name,
          d.vehiclePlate,
          d.plateNumber,
          d.imei,
          d.driverName,
          d.ownerName,
          d.simNumber,
          telem?.address,
          telem?.lastAddress,
        ]
          .filter(Boolean)
          .join(" ")
          .toLowerCase();
        return haystack.includes(query);
      })
      .sort((a, b) => {
        if (frozenOrder) {
          const left = frozenOrder.get(String(a.id)) ?? Number.MAX_SAFE_INTEGER, right = frozenOrder.get(String(b.id)) ?? Number.MAX_SAFE_INTEGER;
          if (left !== right) return left - right;
        }
        return Number(pins.includes(String(b.id))) - Number(pins.includes(String(a.id))) || compareFleet(a, b, fleetSort, telemetry);
      });
  }, [activeStatus, devices, telemetry, vehicleSearch, pins, fleetSort, frozenOrder]);
  // The fleet list is virtualised: only the rows in view (plus a small overscan) are mounted.
  const fleetRowsRef = useRef<HTMLDivElement | null>(null);
  // eslint-disable-next-line react-hooks/incompatible-library -- the virtualizer is read during render by design.
  const fleetRows = useVirtualizer({
    count: visibleDevices.length,
    getScrollElement: () => fleetRowsRef.current,
    estimateSize: () => 120,
    gap: 8,
    paddingStart: 2,
    paddingEnd: 12,
    overscan: 4,
    getItemKey: (index) => String(visibleDevices[index].id),
  });
  const geocodeIds = JSON.stringify([...new Set([selected, detailsDeviceId, hoveredVehicleId,
    ...fleetRows.getVirtualItems().map((item) => String(visibleDevices[item.index].id)),
  ].filter((id): id is string => Boolean(id)))]);
  useEffect(() => {
    let cancelled = false, busy = false;
    const resolve = async () => {
      if (busy) return;
      busy = true;
      try {
        for (const id of JSON.parse(geocodeIds) as string[]) {
          if (cancelled) break;
          const point = telemetry[id], key = addressKey(point ?? null);
          if (!key || addresses[key] || point?.address || point?.lastAddress) continue;
          const label = await reverseGeocode(point.latitude, point.longitude);
          if (!cancelled && label) setAddresses((previous) => ({ ...previous, [key]: label }));
        }
      } finally { busy = false; }
    };
    void resolve();
    const retry = window.setInterval(() => void resolve(), 16000);
    return () => { cancelled = true; window.clearInterval(retry); };
  }, [geocodeIds, telemetry, addresses]);
  const plateCounts = useMemo(() => {
    const counts = new Map<string, number>();
    for (const row of devices) if (row.vehiclePlate) counts.set(String(row.vehiclePlate), (counts.get(String(row.vehiclePlate)) ?? 0) + 1);
    return counts;
  }, [devices]);
  const accountId = account.id;
  const togglePin = useCallback((id: string) => {
    setPins((current) => {
      const next = current.includes(id) ? current.filter((value) => value !== id) : [...current, id];
      try { localStorage.setItem(`st-map-pins:${accountId}`, JSON.stringify(next)); } catch { /* Browser preferences are optional. */ }
      return next;
    });
  }, [accountId]);
  const focusedMarkerId =
    selected ??
    (vehicleSearch.trim() && visibleDevices.length === 1
      ? String(visibleDevices[0].id)
      : "");

  const markers: MarkerData[] = useMemo(
    () =>
      visibleDevices
        .filter((d) => {
          const t = telemetry[d.id];
          return t?.latitude != null && t?.longitude != null;
        })
        .map((d) => {
          const t = telemetry[d.id];
          const key = statKey(t ?? null);
          const motionActive = isMotionActive(t ?? null);
          const ignitionOn = isIgnitionOn(t ?? null);
          const address = addresses[addressKey(t ?? null) ?? ""];
          return {
            id: d.id,
            lat: t.latitude,
            lng: t.longitude,
            color: STATUS_COLOR[key],
            pulsing: motionActive,
            heading: Number(t.headingDeg ?? 35),
            ignition: ignitionOn,
            moving: motionActive,
            motionLabel: motionText(t ?? null),
            objectIcon: d.objectIcon ?? d.icon ?? d.assetIcon ?? d.vehicleType,
            label: markerLabel(d),
            status: key === "offline" ? "inactive" : key,
            hoverLabel: address ? `${hoverLabel(d)} · ${address}` : hoverLabel(d),
            stale: !isFixCurrent(t ?? null),
            fixTime: gpsTime(t ?? null) ?? undefined,
            // Built only when this vehicle's card is shown, not for every vehicle on every update.
            popupHtml: () =>
              vehicleCardHtml(d, t, key, locationLine(d, t ?? null, address), coords(t ?? null)),
          };
        }),
    [addresses, visibleDevices, telemetry],
  );

  function downloadVehicles() {
    const cell = (value: unknown) => {
      const text = String(value ?? "");
      const safe = /^[=+@\-\t\r]/.test(text) ? `'${text}` : text;
      return `"${safe.replace(/"/g, '""')}"`;
    };
    const rows = visibleDevices.map((device) => {
      const point = telemetry[device.id] ?? null;
      return [
        shortName(device),
        device.vehiclePlate ?? device.plateNumber,
        device.imei,
        statKey(point),
        point?.speedKph,
        point?.latitude,
        point?.longitude,
        point?.receivedAt ?? point?.eventTime,
      ];
    });
    const csv = [
      [
        "Vehicle",
        "Plate",
        "IMEI",
        "Status",
        "Speed (km/h)",
        "Latitude",
        "Longitude",
        "Last received",
      ],
      ...rows,
    ]
      .map((row) => row.map(cell).join(","))
      .join("\r\n");
    const url = URL.createObjectURL(
      new Blob(["\uFEFF", csv], { type: "text/csv;charset=utf-8;" }),
    );
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = `live-vehicles-${new Date().toISOString().slice(0, 10)}.csv`;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  // Vehicle details, the dock drawers and the map options share the right-hand side, so only one is open at a time.
  const openDetails = useCallback((id: string) => {
    setActivePanelTab("Objects");
    setFuelOpen(false);
    setOptionsOpen(false);
    setDetailsDeviceId(id);
  }, []);
  function toggleTab(tab: string) {
    setActivePanelTab(activePanelTab === tab ? "Objects" : tab);
    setFuelOpen(false);
    setOptionsOpen(false);
  }
  function toggleOptions() {
    setOptionsOpen((open) => !open);
    setActivePanelTab("Objects");
    setFuelOpen(false);
    setDetailsDeviceId(null);
  }
  const openCamera = useCallback((device: DeviceRow, camera: DeviceRow) => {
    setStreamDevice({ id: String(camera.id), name: fieldText(camera.name, shortName(device)) });
  }, []);

  // Card actions stay the same functions between renders (the cards are memoised), so they read the fleet from a ref.
  const fleetNow = useRef({ devices, cameras: dashcamByVehicle });
  useEffect(() => { fleetNow.current = { devices, cameras: dashcamByVehicle }; }, [devices, dashcamByVehicle]);
  const shareFromCard = useCallback((id: string) => {
    const device = fleetNow.current.devices.find((row) => row.id === id);
    if (device) setSharing(device);
  }, []);
  const tripsFromCard = useCallback((id: string) => {
    setSelected(id);
    setActivePanelTab("Trips");
    setFuelOpen(false);
    setOptionsOpen(false);
  }, []);
  const detailsFromCard = useCallback((id: string) => { setSelected(id); openDetails(id); }, [openDetails]);
  const videoFromCard = useCallback((id: string) => {
    const device = fleetNow.current.devices.find((row) => row.id === id), camera = fleetNow.current.cameras[id];
    if (device && camera) openCamera(device, camera);
  }, [openCamera]);
  const canTrips = canReadModule(account, "history");

  return (
    <div className="st-live-layout">
      {streamDevice && (
        <LiveStreamModal
          deviceId={streamDevice.id}
          name={streamDevice.name}
          onClose={() => setStreamDevice(null)}
        />
      )}
      {toast && <Toast msg={toast} onDone={() => setToast(null)} />}
      {mapError && <div className="st-map-error" role="alert">{mapError}<button className="st-button" onClick={() => void load(true)}>Retry</button></div>}
      {detailsDevice && !drawerOpen && (
        <VehicleDetailsModal
          device={detailsDevice}
          telem={telemetry[detailsDevice.id] ?? null}
          fuel={fuelByVehicle[detailsDevice.id]}
          address={locationLine(
            detailsDevice,
            telemetry[detailsDevice.id] ?? null,
            addresses[addressKey(telemetry[detailsDevice.id] ?? null) ?? ""],
          )}
          onClose={() => setDetailsDeviceId(null)}
          onControl={canControl ? handleAssetControl : undefined}
        />
      )}
      <ConfirmDialog
        open={control !== null}
        title={control?.action === "immobilise" ? "Immobilise vehicle" : "Enable engine"}
        message={control ? (control.action === "immobilise"
          ? `Immobilise ${shortName(control.device)}? Only continue after confirming the vehicle is safely parked. The command is sent to the vehicle's device.`
          : `Send the engine restore command to ${shortName(control.device)}'s device?`) : ""}
        confirmLabel={control?.action === "immobilise" ? "Immobilise" : "Enable engine"}
        busyLabel="Sending…"
        busy={controlBusy}
        error={controlError}
        onConfirm={() => void submitControl()}
        onClose={closeControl}
      >
        <label className="st-field">
          <span>Your password</span>
          <input className="st-input" type="password" autoComplete="current-password" required value={controlPassword} onChange={(event) => setControlPassword(event.target.value)} />
        </label>
      </ConfirmDialog>
      <div className="st-live-canvas">
        <MapboxMap
          {...tools.mapProps}
          markers={markers}
          route={liveTrail.path}
          routeBreaks={liveTrail.breaks}
          fitRoute={false}
          flyToId={focusedMarkerId}
          focusId={selected}
          cardAvoid={CARD_AVOID}
          center={[3.3792, 6.5244]}
          zoom={12}
          viewKey={`live:${account.id}:${scopeKey}`}
          style={MAP_STYLES.find((item) => item.id === mapStyle)?.style}
          className="h-full w-full"
          onMarkerClick={setSelected}
          onMarkerHover={setHoveredVehicleId}
        />
        {tools.drawToolbar}
        {!optionsOpen && tools.activeTool(toggleOptions)}
      </div>
      {sharing && <ShareLocationDialog deviceId={String(sharing.id)} name={shortName(sharing)} onClose={() => setSharing(null)} />}
      {vehiclePanelOpen && (
        <aside id="st-vehicle-panel" data-sheet={sheet} className={`st-live-list${visibleDevices.length || loading ? "" : " is-empty"}`} aria-label="Vehicles" onPointerEnter={() => setFrozenOrder(new Map(visibleDevices.map((device, index) => [String(device.id), index])))} onPointerLeave={() => setFrozenOrder(null)}>
          <button type="button" className="st-sheet-handle" aria-label={sheet === "full" ? "Fold fleet list" : "Expand fleet list"} title="Drag or tap to resize" onPointerDown={sheetDown} onPointerMove={sheetMove} onPointerUp={sheetUp} onPointerCancel={sheetUp}><span /></button>
          <div className="st-live-list-head">
            <div className="st-live-list-title">
              <h2 className="st-live-list-name">
                All vehicles <span>{statusCounts.all}</span>
              </h2>
              <div>
                {/* One toggle: motion status or connectivity decides what the cells count and the rows say. */}
                <button
                  type="button"
                  className={`st-icon-button st-live-mode-toggle${statusMode === "connectivity" ? " is-active" : ""}`}
                  aria-pressed={statusMode === "connectivity"}
                  aria-label={statusMode === "connectivity" ? "Showing connectivity. Switch to motion status" : "Showing motion status. Switch to connectivity"}
                  title={statusMode === "connectivity" ? "Connectivity: online, offline, never connected. Click for motion status" : "Motion status. Click for connectivity"}
                  onClick={() => { setStatusMode(statusMode === "motion" ? "connectivity" : "motion"); setActiveStatus("all"); }}
                >
                  {statusMode === "connectivity" ? <FiWifi size={16} /> : <FiActivity size={16} />}
                </button>
                <button
                  className="st-icon-button"
                  aria-label="Refresh vehicles"
                  onClick={() => void load(true)}
                >
                  <FiRefreshCw size={16} />
                </button>
                <details className="st-live-filter st-live-sort">
                  <summary
                    className="st-icon-button"
                    aria-label={`Sort fleet: ${FLEET_SORTS.find((item) => item.key === fleetSort)?.label ?? "Last update"}`}
                    title={`Sort: ${FLEET_SORTS.find((item) => item.key === fleetSort)?.label ?? "Last update"}`}
                    data-active={fleetSort !== "updated" || undefined}
                  >
                    <LuArrowUpDown size={16} />
                  </summary>
                  <div className="st-popover st-sort-menu" role="menu" aria-label="Sort fleet">
                    {FLEET_SORTS.map((item) => (
                      <button
                        key={item.key}
                        type="button"
                        role="menuitemradio"
                        aria-checked={fleetSort === item.key}
                        className={fleetSort === item.key ? "is-on" : undefined}
                        onClick={(event) => { setFleetSort(item.key); event.currentTarget.closest("details")?.removeAttribute("open"); }}
                      >
                        {item.label}
                      </button>
                    ))}
                  </div>
                </details>
                <details className="st-live-filter">
                  <summary
                    className="st-icon-button"
                    aria-label="Filter vehicles"
                  >
                    <FiSliders size={16} />
                  </summary>
                  <div className="st-popover">
                    <label className="st-field">
                      <span>Vehicle status</span>
                      <select
                        className="st-input"
                        value={activeStatus}
                        onChange={(event) =>
                          setActiveStatus(
                            event.target.value as typeof activeStatus,
                          )
                        }
                      >
                        {[...STATUS_FILTERS, ...CONNECTIVITY_FILTERS].map((item) => (
                          <option key={item.key} value={item.key}>
                            {item.label}
                          </option>
                        ))}
                      </select>
                    </label>
                    <button
                      className="st-button st-small"
                      onClick={downloadVehicles}
                    >
                      Export visible vehicles
                    </button>
                  </div>
                </details>
                <button type="button" className="st-icon-button" aria-label="Hide vehicle list" title="Hide vehicle list" aria-expanded="true" aria-controls="st-vehicle-panel" onClick={() => { setFrozenOrder(null); setVehiclePanelOpen(false); }}><FiChevronsLeft size={16} /></button>
              </div>
            </div>
            <label className="st-search">
              <FiSearch size={15} />
              <input
                value={vehicleSearch}
                onChange={(event) => setVehicleSearch(event.target.value)}
                aria-label="Search live fleet"
                placeholder="Search name, plate, IMEI or driver"
              />
            </label>
            <VehicleStatusSummary
              counts={statusCounts}
              active={activeStatus}
              onChange={setActiveStatus}
              mode={statusMode}
            />
          </div>
          <div className="st-live-rows" ref={fleetRowsRef}>
            {loading ? (
              <div className="st-live-skeleton" role="status" aria-label="Loading vehicles">
                {Array.from({ length: 4 }, (_, index) => <div key={index} className="st-live-skeleton-row"><span /><span /><span /></div>)}
              </div>
            ) : !visibleDevices.length ? (
              <div className="st-empty">
                {devices.length
                  ? "No vehicles match your filters."
                  : "No licensed vehicles on this page."}
              </div>
            ) : (
              <div className="st-live-virtual" style={{ height: fleetRows.getTotalSize(), position: "relative" }}>
                {fleetRows.getVirtualItems().map((item) => {
                  const device = visibleDevices[item.index],
                    point = telemetry[device.id] ?? null,
                    key = statKey(point),
                    facts = vehicleFacts(point),
                    power = powerReading(facts),
                    seen = point?.receivedAt ?? point?.eventTime;
                  return (
                    <div
                      key={device.id}
                      data-index={item.index}
                      ref={fleetRows.measureElement}
                      style={{ position: "absolute", top: 0, left: 0, width: "100%", transform: `translateY(${item.start}px)` }}
                    >
                      <FleetRow
                        fuelText={vehicleFuelText(fuelByVehicle[device.id])}
                        fuelShort={vehicleFuelShort(fuelByVehicle[device.id])}
                        cameraText={vehicleCameraText(dashcamByVehicle[device.id])}
                        lastKnown={key === "offline" && Boolean(seen)}
                        ignition={facts.ignition}
                        speedText={facts.speed}
                        powerLabel={power?.label ?? null}
                        powerText={power?.value ?? null}
                        powerTitle={power?.title ?? null}
                        powerTone={power?.tone ?? null}
                        odometerText={facts.odometer}
                        satellitesText={facts.satellites}
                        id={device.id}
                        name={shortName(device)}
                        status={key === "offline" ? "inactive" : key}
                        timeText={seen ? `${key === "offline" ? "Last known values," : "Last data"} ${timeAgo(seen)}` : "No data yet"}
                        location={locationLine(device, point, addresses[addressKey(point) ?? ""])}
                        trackerCount={device.vehiclePlate ? plateCounts.get(String(device.vehiclePlate)) ?? 1 : 1}
                        selected={selected === device.id}
                        pinned={pins.includes(String(device.id))}
                        onSelect={setSelected}
                        onTogglePin={togglePin}
                        canTrips={canTrips}
                        onShare={shareFromCard}
                        onTrips={tripsFromCard}
                        onDetails={detailsFromCard}
                        onVideo={videoFromCard}
                      />
                    </div>
                  );
                })}
              </div>
            )}
            {nextCursor && !loading && (
              <div ref={listEnd} className="st-empty" role="status" aria-live="polite">
                Loading more vehicles…
              </div>
            )}
          </div>
        </aside>
      )}
      {!vehiclePanelOpen&&<button
        className="st-live-reopen"
        aria-label="Show vehicle list"
        title="Show vehicle list"
        aria-expanded="false"
        aria-controls="st-vehicle-panel"
        onClick={() => setVehiclePanelOpen(open => !open)}
      >
        <FiChevronsRight />
      </button>}
      <div className="st-map-tools">
        {selectedDevice && (
          <div className="st-map-tool-group is-vehicle">
            <button
              aria-label="Share selected vehicle"
              title="Share selected vehicle"
              onClick={(event) => handleShare(event, selectedDevice)}
            >
              <FiShare2 />
            </button>
            <button
              aria-label="Driver details"
              title="Driver details"
              onClick={() => openDetails(selectedDevice.id)}
            >
              <FiUser />
            </button>
            <button
              aria-label="Copy vehicle coordinates"
              title="Copy vehicle coordinates"
              onClick={(event) =>
                copyCoordinates(event, telemetry[selectedDevice.id] ?? null)
              }
            >
              <FiCopy />
            </button>
          </div>
        )}
        <div className="st-map-tool-group">
          <button
            aria-label="Recenter map"
            title="Recentre map"
            onClick={() => window.dispatchEvent(new CustomEvent("st-map:fit"))}
          >
            <FiCrosshair />
          </button>
          <button
            aria-label="Full screen map"
            title="Full screen"
            onClick={() => {
              const node = document.querySelector(".st-live-layout");
              if (document.fullscreenElement) void document.exitFullscreen();
              else if (node)
                void node
                  .requestFullscreen()
                  .catch(() => notify("Full screen is not available."));
            }}
          >
            <FiMaximize />
          </button>
        </div>
        <button ref={optionsButton} type="button" className="st-map-more" aria-expanded={optionsOpen} aria-controls="st-map-options" aria-label="More options" title="Map style, layers and drawing" onClick={toggleOptions}>
          <FiChevronLeft aria-hidden="true" />
          <span>More options</span>
        </button>
      </div>
      {optionsOpen && (
        <MapOptions
          mapStyles={MAP_STYLES}
          active={mapStyle}
          onStyle={setMapStyle}
          onClose={closeOptions}
          trail={{
            on: trailEnabled && canTrips,
            disabled: !canTrips,
            onChange: setTrailEnabled,
            hint: !canTrips
              ? "History is not enabled for your role or account"
              : trailEnabled && selected && trailResult?.id === selected && trailResult.error
                ? trailResult.error
                : selected ? "Last 30 minutes of recorded GPS fixes" : "Last 30 minutes of the selected vehicle",
          }}
        >
          {tools.options}
        </MapOptions>
      )}
      {selectedDevice && (
        <button
          className="st-exit-focus"
          onClick={() => {
            setSelected(null);
            setFuelOpen(false);
            setActivePanelTab("Objects");
          }}
        >
          <FiX size={14} />
          Exit focus
        </button>
      )}
      <nav className="st-map-dock" aria-label="Map tools">
        <button disabled={!canTrips} title={!canTrips ? "History is not enabled for your role or account" : "Recorded trips"} onClick={() => toggleTab("Trips")} aria-pressed={activePanelTab === "Trips"}><FiActivity /><span>Trips</span></button>
        <button
          onClick={() => toggleTab("Geofence")}
          aria-pressed={activePanelTab === "Geofence"}
        >
          <FiHexagon />
          <span>Geofences</span>
        </button>
        <button
          onClick={() => toggleTab("Landmark")}
          aria-pressed={activePanelTab === "Landmark"}
        >
          <FiMapPin />
          <span>POIs</span>
        </button>
        <button
          onClick={() => toggleTab("Notifications")}
          aria-pressed={activePanelTab === "Notifications"}
        >
          <FiAlertTriangle />
          <span>Alerts</span>
        </button>
        <hr />
        <button
          disabled={!selectedDevice}
          title={!selectedDevice ? "Select a vehicle first" : "Vehicle details"}
          onClick={() =>
            selectedDevice && openDetails(selectedDevice.id)
          }
        >
          <FiInfo />
          <span>Details</span>
        </button>
        <button
          disabled={!selectedDevice}
          title={
            !selectedDevice ? "Select a vehicle first" : "History and replay"
          }
          onClick={() => toggleTab("History")}
          aria-pressed={activePanelTab === "History"}
        >
          <FiPlay />
          <span>Replay</span>
        </button>
        <button
          disabled={!selectedDevice}
          title={!selectedDevice ? "Select a vehicle first" : "Remote control"}
          onClick={() =>
            selectedDevice && openDetails(selectedDevice.id)
          }
        >
          <FiLock />
          <span>Control</span>
        </button>
        <button
          disabled={!selectedDevice}
          title={!selectedDevice ? "Select a vehicle first" : "Fuel history"}
          onClick={() => {
            setFuelOpen((value) => !value);
            setActivePanelTab("Objects");
            setOptionsOpen(false);
          }}
          aria-pressed={fuelOpen}
        >
          <FiDroplet />
          <span>Fuel</span>
        </button>
        <button
          disabled={!selectedDevice || !dashcamByVehicle[selectedDevice.id]}
          title={
            !selectedDevice
              ? "Select a vehicle first"
              : !dashcamByVehicle[selectedDevice.id]
                ? "No camera assigned"
                : "Live video"
          }
          onClick={() => {
            const camera =
              selectedDevice && dashcamByVehicle[selectedDevice.id];
            if (selectedDevice && camera) openCamera(selectedDevice, camera);
          }}
        >
          <FiCamera />
          <span>Video</span>
        </button>
      </nav>
      {(activePanelTab !== "Objects" || fuelOpen) && !tools.hideZonePanel && (
        <aside
          className="st-live-drawer"
          aria-label={
            fuelOpen
              ? "Fuel"
              : activePanelTab === "History"
                ? "History and replay"
                : activePanelTab
          }
        >
          <header className="st-drawer-head">
            <span className="st-drawer-icon" aria-hidden="true">
              {fuelOpen ? <FiDroplet /> : activePanelTab === "Geofence" ? <FiHexagon /> : activePanelTab === "Landmark" ? <FiMapPin /> : activePanelTab === "Trips" ? <FiActivity /> : activePanelTab === "History" ? <FiPlay /> : <FiAlertTriangle />}
            </span>
            <span className="st-drawer-titles">
              <strong>
                {fuelOpen
                  ? "Fuel"
                  : activePanelTab === "History"
                    ? "History & replay"
                    : activePanelTab === "Geofence"
                      ? "Geofences"
                      : activePanelTab === "Landmark"
                        ? "Points of interest"
                        : activePanelTab === "Trips" ? "Trips" : "Alerts"}
              </strong>
              <small>{fuelOpen && selectedDevice ? shortName(selectedDevice) : activePanelTab === "Geofence" || activePanelTab === "Landmark" ? "Saved for your accounts" : selectedDevice ? shortName(selectedDevice) : "Whole fleet"}</small>
            </span>
            <button
              className="st-icon-button"
              aria-label="Close map drawer"
              onClick={() => {
                setActivePanelTab("Objects");
                setFuelOpen(false);
              }}
            >
              <FiX />
            </button>
          </header>
          <div className="st-live-drawer-body">
            {activePanelTab === "Trips" ? <MapTripsPanel key={selected ?? "fleet"} devices={devices.map((device) => ({ id: String(device.id), vehiclePlate: device.vehiclePlate, name: device.name }))} selectedId={selected} /> : fuelOpen && selectedDevice ? (
              <MapFuelPanel
                key={selectedDevice.id}
                deviceId={selectedDevice.id}
                latest={fuelByVehicle[selectedDevice.id] ?? null}
              />
            ) : activePanelTab === "Geofence" || activePanelTab === "Landmark" ? (
              tools.zonePanel(activePanelTab === "Geofence" ? "zones" : "places")
            ) : (
              <LiveTabPanel
                tab={activePanelTab}
                rows={tabRows}
                loading={tabLoading}
                devices={devices}
                selectedDeviceId={selected}
                notificationPreset={notificationPreset}
              />
            )}
          </div>
        </aside>
      )}
    </div>
  );
}
