"use client";
import { useCallback, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from "react";
import { FiX } from "react-icons/fi";
import styles from "./ScheduledReports.module.css";

export type ConfirmDialogProps = {
  open: boolean;
  title: string;
  message: ReactNode;
  confirmLabel: string;
  busyLabel?: string;
  busy?: boolean;
  error?: string;
  /** Extra form controls, for example a password field. */
  children?: ReactNode;
  onConfirm: () => void;
  onClose: () => void;
};

/** Shared Signature confirmation dialog. Replaces native confirm/alert prompts. */
export default function ConfirmDialog({ open, title, message, confirmLabel, busyLabel, busy = false, error, children, onConfirm, onClose }: ConfirmDialogProps) {
  const dialog = useRef<HTMLDialogElement>(null), titleId = useId();
  useEffect(() => {
    const element = dialog.current;
    if (!element) return;
    if (open && !element.open) element.showModal();
    else if (!open && element.open) element.close();
  }, [open]);
  function submit(event: FormEvent) {
    event.preventDefault();
    if (!busy) onConfirm();
  }
  return <dialog ref={dialog} className={`${styles.dialog} st-modal-sm`} aria-labelledby={titleId} onCancel={(event) => { event.preventDefault(); if (!busy) onClose(); }} onClose={() => { if (open && !busy) onClose(); }}>
    <header><h2 id={titleId}>{title}</h2><button type="button" className="st-icon-button" aria-label="Close confirmation" disabled={busy} onClick={onClose}><FiX /></button></header>
    <form onSubmit={submit}>
      <div className={styles.body}>{typeof message === "string" ? <p>{message}</p> : message}{children}{error && <p className="st-error" role="alert">{error}</p>}</div>
      <footer><button type="button" className="st-button" disabled={busy} onClick={onClose}>Cancel</button><button className="st-button st-primary" disabled={busy}>{busy ? busyLabel ?? "Working…" : confirmLabel}</button></footer>
    </form>
  </dialog>;
}

type ConfirmRequest = { title: string; message: ReactNode; confirmLabel: string };

/** Promise-based confirmation for simple yes/no decisions. Render the returned element once. */
export function useConfirm(): [(request: ConfirmRequest) => Promise<boolean>, ReactNode] {
  const [request, setRequest] = useState<(ConfirmRequest & { resolve: (value: boolean) => void }) | null>(null);
  const confirm = useCallback((next: ConfirmRequest) => new Promise<boolean>((resolve) => {
    setRequest((current) => { current?.resolve(false); return { ...next, resolve }; });
  }), []);
  const settle = (value: boolean) => { request?.resolve(value); setRequest(null); };
  const element = <ConfirmDialog open={request !== null} title={request?.title ?? ""} message={request?.message ?? ""} confirmLabel={request?.confirmLabel ?? "Confirm"} onConfirm={() => settle(true)} onClose={() => settle(false)} />;
  return [confirm, element];
}
