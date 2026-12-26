"use client";
import type { ReactNode } from "react";
import { FiActivity, FiCamera, FiDroplet, FiInfo, FiMapPin, FiPlay, FiShare2, FiX } from "react-icons/fi";
import { StatusPill, VehiclePills, vehiclePills } from "./FleetRow";
import { shortName, statKey, timeAgo, type DeviceRow } from "./fleetModel";

type Props = {
  device: DeviceRow;
  telem: DeviceRow | null;
  fuel?: DeviceRow;
  camera?: DeviceRow;
  address: string;
  canTrips: boolean;
  onClose: () => void;
  onDetails: () => void;
  onReplay: () => void;
  onTrips: () => void;
  onFuel: () => void;
  onVideo: () => void;
  onShare: () => void;
};

/** Phones: the chosen vehicle docked at the foot of the map with everything that can be done with it. */
export default function SelectedVehicleCard({ device, telem, fuel, camera, address, canTrips, onClose, onDetails, onReplay, onTrips, onFuel, onVideo, onShare }: Props) {
  const key = statKey(telem), offline = key === "offline", seen = telem?.receivedAt ?? telem?.eventTime;
  const actions: { label: string; icon: ReactNode; run: () => void; disabled?: boolean }[] = [
    { label: "Details", icon: <FiInfo />, run: onDetails },
    { label: "Replay", icon: <FiPlay />, run: onReplay, disabled: !canTrips },
    { label: "Trips", icon: <FiActivity />, run: onTrips, disabled: !canTrips },
    { label: "Fuel", icon: <FiDroplet />, run: onFuel },
    ...(camera ? [{ label: "Video", icon: <FiCamera />, run: onVideo }] : []),
    { label: "Share", icon: <FiShare2 />, run: onShare },
  ];
  return (
    <section className="st-map-vehicle" aria-label={`Selected vehicle ${shortName(device)}`}>
      <header>
        <strong>{shortName(device)}</strong>
        <StatusPill status={offline ? "inactive" : key} />
        <button type="button" className="st-icon-button" aria-label="Close selected vehicle" onClick={onClose}><FiX size={18} /></button>
      </header>
      <p><FiMapPin aria-hidden="true" /><span>{address}</span><small>{seen ? timeAgo(seen) : "No data yet"}</small></p>
      <VehiclePills pills={vehiclePills(telem, fuel, camera, offline)} lastKnown={offline && Boolean(seen)} />
      <div className="st-map-vehicle-actions">
        {actions.map((action) => (
          <button key={action.label} type="button" disabled={action.disabled} onClick={action.run}>
            {action.icon}
            <span>{action.label}</span>
          </button>
        ))}
      </div>
    </section>
  );
}
