"use client";
import { useEffect, useState } from "react";
import Image from "next/image";
import Link from "next/link";
import { FiActivity, FiAlertTriangle, FiBattery, FiClock, FiCrosshair, FiDroplet, FiLock, FiMapPin, FiNavigation, FiPower, FiUser, FiWifi, FiX } from "react-icons/fi";
import CommandsDialog from "@/components/signature/CommandsDialog";
import { alertLabel } from "@/lib/alertLabel";
import { cleanCarrier, cleanSim } from "@/lib/simText";
import { STATUS_COLOR, cardObjectIcon, coords, gpsTime, isFixCurrent, isRecentlyReporting, numberFrom, powerReading, shortName, statKey, statusText, timeAgo, vehicleFacts, vehicleFuelText, type DeviceRow } from "./fleetModel";

/** Everything known about one vehicle: a docked panel beside the map, a bottom sheet on phones. */
export default function VehicleDetails({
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
