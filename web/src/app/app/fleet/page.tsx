"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import FleetList from "@/components/live/FleetList";
import VehicleDetails from "@/components/live/VehicleDetails";
import { addressKey, locationLine } from "@/components/live/fleetModel";
import { useLiveFleet, useVehicleAddresses } from "@/components/live/useLiveFleet";
import { useVehicleDialogs } from "@/components/live/useVehicleDialogs";
import { canReadModule } from "@/components/signature/access";
import TenantPicker from "@/components/signature/TenantPicker";
import { useWorkspace } from "@/components/signature/WorkspaceContext";

export default function FleetPage() {
  const { scope, account } = useWorkspace();
  return <Fleet key={JSON.stringify([account.id, account.roles, account.moduleAccess, scope])} />;
}

/** The live vehicle list as a page of its own. A vehicle opens on the map; its actions open here. */
function Fleet() {
  const { account, tenants, scope } = useWorkspace();
  const router = useRouter();
  const params = useSearchParams();
  const fleet = useLiveFleet({ focusedDevice: null, requestedStatus: params.get("status") });
  const { devices, visibleDevices, telemetry, fuelByVehicle, dashcamByVehicle } = fleet;
  const { dialogs, openShare, openCamera, onControl } = useVehicleDialogs();
  const [detailsId, setDetailsId] = useState<string | null>(null);
  const details = devices.find((device) => device.id === detailsId) ?? null;
  const addresses = useVehicleAddresses([detailsId], telemetry);
  // Card actions stay the same functions between renders (the cards are memoised), so they read the fleet from a ref.
  const latest = useRef({ devices, cameras: dashcamByVehicle });
  useEffect(() => { latest.current = { devices, cameras: dashcamByVehicle }; }, [devices, dashcamByVehicle]);
  const openOnMap = useCallback((id: string) => router.push(`/app/map?vehicle=${encodeURIComponent(id)}`), [router]);
  const openTrips = useCallback((id: string) => router.push(`/app/history?deviceId=${encodeURIComponent(id)}`), [router]);
  const share = useCallback((id: string) => {
    const device = latest.current.devices.find((row) => row.id === id);
    if (device) openShare(device);
  }, [openShare]);
  const video = useCallback((id: string) => {
    const device = latest.current.devices.find((row) => row.id === id), camera = latest.current.cameras[id];
    if (device && camera) openCamera(device, camera);
  }, [openCamera]);
  const point = details ? telemetry[details.id] ?? null : null;
  return (
    <div
      className="st-fleet-page"
      onPointerEnter={() => fleet.setFrozenOrder(new Map(visibleDevices.map((device, index) => [String(device.id), index])))}
      onPointerLeave={() => fleet.setFrozenOrder(null)}
    >
      {dialogs}
      {fleet.error && <div className="st-error" role="alert">{fleet.error} <button type="button" onClick={() => void fleet.reload(true)}>Retry</button></div>}
      <FleetList
        fleet={fleet}
        grid
        selected={detailsId}
        canTrips={canReadModule(account, "history")}
        controls={(tenants.length > 1 || scope !== null) && <TenantPicker />}
        onSelect={openOnMap}
        onShare={share}
        onTrips={openTrips}
        onDetails={setDetailsId}
        onVideo={video}
      />
      {details && (
        <VehicleDetails
          device={details}
          telem={point}
          fuel={fuelByVehicle[details.id]}
          address={locationLine(details, point, addresses[addressKey(point) ?? ""])}
          onClose={() => setDetailsId(null)}
          onControl={onControl}
        />
      )}
    </div>
  );
}
