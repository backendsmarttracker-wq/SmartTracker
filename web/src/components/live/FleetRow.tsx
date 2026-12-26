"use client";
import { memo, type MouseEvent, type ReactNode } from "react";
import { FiActivity, FiBattery, FiBookmark, FiCamera, FiDroplet, FiInfo, FiMapPin, FiNavigation, FiPower, FiShare2, FiZap } from "react-icons/fi";
import { LuGauge, LuSatellite } from "react-icons/lu";
import { powerReading, vehicleCameraText, vehicleFacts, vehicleFuelShort, vehicleFuelText, type DeviceRow } from "./fleetModel";

type PillTone = "good" | "bad" | "live" | "fuel" | "video" | "off";
export type VehiclePill = { id: string; text: string; title: string; tone?: PillTone };

const PILL_ICONS: Record<string, ReactNode> = {
  ignition: <FiPower />,
  speed: <LuGauge />,
  power: <FiZap />,
  battery: <FiBattery />,
  fuel: <FiDroplet />,
  camera: <FiCamera />,
  odometer: <FiNavigation />,
  satellites: <LuSatellite />,
};

/**
 * The readings of one vehicle as short labels that need no caption, most useful first. Ignition and speed always show;
 * the rest only when this vehicle reports them. `lastKnown` readings are past values, so they never look live.
 */
export function vehiclePills(telem: DeviceRow | null, fuel: DeviceRow | undefined, camera: DeviceRow | undefined, lastKnown: boolean): VehiclePill[] {
  const facts = vehicleFacts(telem), power = powerReading(facts), fuelText = vehicleFuelText(fuel), cameraText = vehicleCameraText(camera);
  const moving = !lastKnown && Number(telem?.speedKph ?? 0) > 5;
  const pills: VehiclePill[] = [
    { id: "ignition", text: facts.ignition ? `Ignition ${facts.ignition.toLowerCase()}` : "Ignition —", title: facts.ignition ? "Ignition" : "Ignition is not reported", tone: facts.ignition === "On" ? "good" : "off" },
    { id: "speed", text: facts.speed ?? "— km/h", title: "Speed", tone: moving ? "live" : "off" },
  ];
  if (power) pills.push({
    id: power.label.toLowerCase().includes("battery") ? "battery" : "power",
    text: power.label === "Battery" ? power.value : `${power.label === "Power" ? "Power" : "Tracker"} ${power.value === "OK" ? power.value : power.value.toLowerCase()}`,
    title: power.title,
    tone: power.tone,
  });
  if (fuelText) pills.push({ id: "fuel", text: `Fuel ${vehicleFuelShort(fuel)}`, title: fuelText, tone: "fuel" });
  if (cameraText) pills.push({ id: "camera", text: cameraText.replace(/^Camera( · )?/, "") || "Camera", title: cameraText, tone: "video" });
  if (facts.odometer) pills.push({ id: "odometer", text: facts.odometer, title: "Odometer" });
  if (facts.satellites) pills.push({ id: "satellites", text: `${facts.satellites} sats`, title: "GPS satellites" });
  return pills;
}

/** One line of pills; those that do not fit are left out whole, never cut. */
export function VehiclePills({ pills, lastKnown }: { pills: VehiclePill[]; lastKnown: boolean }) {
  return (
    <ul className="st-vehicle-pills" data-last-known={lastKnown || undefined} aria-label={lastKnown ? "Last known readings" : "Readings"}>
      {pills.map((pill) => (
        <li key={pill.id} data-tone={pill.tone} title={lastKnown ? `Last known. ${pill.title}` : pill.title}>
          <span aria-hidden="true">{PILL_ICONS[pill.id]}</span>
          {pill.text}
        </li>
      ))}
    </ul>
  );
}

export function StatusPill({ status }: { status: string }) {
  return <b className="st-status-pill" data-status={status}>{status[0].toUpperCase() + status.slice(1)}</b>;
}

type FleetRowProps = {
  id: string;
  name: string;
  status: string;
  timeText: string;
  location: string;
  /** The vehicle is not reporting, so every pill is its last known value. */
  lastKnown: boolean;
  /** JSON of the pills: a string, so an unchanged vehicle keeps its memoised card. */
  pills: string;
  hasCamera: boolean;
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
const FleetRow = memo(function FleetRow({ id, name, status, timeText, location, lastKnown, pills, hasCamera, trackerCount, selected, pinned, canTrips, onSelect, onTogglePin, onShare, onTrips, onDetails, onVideo }: FleetRowProps) {
  const act = (run: (id: string) => void) => (event: MouseEvent) => {
    event.stopPropagation();
    run(id);
  };
  return (
    <article
      className={`st-fleet-card${selected ? " is-selected" : ""}`}
      data-status={status}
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
          {hasCamera && <button type="button" aria-label={`Live video of ${name}`} title="Live video" onClick={act(onVideo)}><FiCamera /></button>}
          <button type="button" aria-label={`Details of ${name}`} title="Vehicle details" onClick={act(onDetails)}><FiInfo /></button>
        </span>
      </div>
      <div className="st-fleet-card-state">
        <StatusPill status={status} />
        <span>{timeText}</span>
      </div>
      <div className="st-fleet-card-place" title={location}>
        <FiMapPin aria-hidden="true" />
        <span>{location}</span>
      </div>
      <VehiclePills pills={JSON.parse(pills) as VehiclePill[]} lastKnown={lastKnown} />
    </article>
  );
});
export default FleetRow;
