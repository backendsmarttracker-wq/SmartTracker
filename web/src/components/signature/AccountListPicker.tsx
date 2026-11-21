"use client";
import { useEffect, useState } from "react";
import { FiX } from "react-icons/fi";
import AccountPicker from "./AccountPicker";
import styles from "./AccountListPicker.module.css";

/** Several accounts chosen one at a time with the shared account picker; an empty list means every readable account. */
export default function AccountListPicker({ endpoint = "/api/accounts", value, onChange, disabled = false, label = "Accounts", max = 100 }: { endpoint?: string; value: string[]; onChange: (ids: string[]) => void; disabled?: boolean; label?: string; max?: number }) {
  const [names, setNames] = useState<Record<string, string>>({});
  const unnamed = value.filter((id) => !names[id]).join(",");
  useEffect(() => {
    if (!unnamed) return;
    const controller = new AbortController();
    Promise.all(unnamed.split(",").map((id) => fetch(`${endpoint}/${encodeURIComponent(id)}`, { signal: controller.signal, cache: "no-store" })
      .then(async (response) => { if (!response.ok) throw Error(); const row = await response.json(); return [id, String(row.name ?? "Account")] as const; })
      .catch(() => [id, "Account unavailable"] as const)))
      .then((rows) => { if (!controller.signal.aborted) setNames((current) => ({ ...current, ...Object.fromEntries(rows) })); });
    return () => controller.abort();
  }, [endpoint, unnamed]);
  return <div className="st-form-stack">
    {value.length ? <ul className={styles.chips} aria-label={`Selected ${label.toLowerCase()}`}>{value.map((id) => <li key={id} className={styles.chip}>{names[id] ?? "Loading account…"}<button type="button" aria-label={`Remove ${names[id] ?? "account"}`} disabled={disabled} onClick={() => onChange(value.filter((item) => item !== id))}><FiX /></button></li>)}</ul> : <small>All accounts you can read</small>}
    <AccountPicker endpoint={endpoint} label={label} emptyLabel={value.length >= max ? `At most ${max} accounts` : "Add an account…"} value="" disabled={disabled || value.length >= max} onChange={(id, name) => { if (!id || value.includes(id)) return; if (name) setNames((current) => ({ ...current, [id]: name })); onChange([...value, id]); }} />
  </div>;
}
