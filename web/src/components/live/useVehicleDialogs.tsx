"use client";
import { useCallback, useEffect, useState } from "react";
import { FiX } from "react-icons/fi";
import LiveStreamModal from "@/components/LiveStreamModal";
import { canManageDevices } from "@/components/signature/access";
import ConfirmDialog from "@/components/signature/ConfirmDialog";
import ShareLocationDialog from "@/components/signature/ShareLocationDialog";
import { useWorkspace } from "@/components/signature/WorkspaceContext";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { fieldText, shortName, type DeviceRow } from "./fleetModel";

function Toast({ msg, onDone }: { msg: string; onDone: () => void }) {
  useEffect(() => {
    const t = setTimeout(onDone, 2800);
    return () => clearTimeout(t);
  }, [onDone]);
  return (
    <div
      className="st-toast"
      role="status"
    >
      {msg}
      <button onClick={onDone} aria-label="Close notification">
        <FiX size={14} />
      </button>
    </div>
  );
}

/** Dialogs a vehicle can open from the map or the fleet page: live video, share location and remote engine control. */
export function useVehicleDialogs() {
  const { account } = useWorkspace();
  const canControl = canManageDevices(account);
  const [toast, setToast] = useState<string | null>(null);
  const [sharing, setSharing] = useState<DeviceRow | null>(null);
  const [streamDevice, setStreamDevice] = useState<{ id: string; name: string } | null>(null);
  const notify = (msg: string) => setToast(msg);
  const clearToast = useCallback(() => setToast(null), []);
  const openCamera = useCallback((device: DeviceRow, camera: DeviceRow) => {
    setStreamDevice({ id: String(camera.id), name: fieldText(camera.name, shortName(device)) });
  }, []);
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

  const dialogs = (
    <>
      {streamDevice && (
        <LiveStreamModal
          deviceId={streamDevice.id}
          name={streamDevice.name}
          onClose={() => setStreamDevice(null)}
        />
      )}
      {toast && <Toast msg={toast} onDone={clearToast} />}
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
      {sharing && <ShareLocationDialog deviceId={String(sharing.id)} name={shortName(sharing)} onClose={() => setSharing(null)} />}
    </>
  );
  return { dialogs, notify, openShare: setSharing, openCamera, streaming: Boolean(streamDevice), onControl: canControl ? handleAssetControl : undefined };
}
