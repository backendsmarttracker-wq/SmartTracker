"use client";
import { useEffect, useState } from "react";
import Link from "next/link";
import SearchableSelect from "./SearchableSelect";
type Pack = { id: string; organisationName: string; planName: string; revoked: boolean; available: number; durationDays: number };
export default function LicencePackPicker({ accountId, value, onChange, disabled = false }: { accountId: string; value: string; onChange: (id: string) => void; disabled?: boolean }) {
  const [result, setResult] = useState<{ key: string; rows: Pack[]; error: string }>({ key: "", rows: [], error: "" });
  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      const rows: Pack[] = [];
      for (let page = 0; ; page++) {
        const query = new URLSearchParams({ page: String(page), size: "100" }); if (accountId) query.set("organisationId", accountId);
        const response = await fetch(`/api/licences?${query}`, { signal: controller.signal, cache: "no-store" }); const body = await response.json();
        if (!response.ok) throw Error(body.message ?? "Licence inventory unavailable");
        rows.push(...(body.content ?? []).filter((pack: Pack) => !pack.revoked && pack.available > 0)); if (body.last !== false) break;
      }
      if (!controller.signal.aborted) setResult({ key: accountId, rows, error: "" });
    }
    load().catch(cause => { if (!controller.signal.aborted) setResult({ key: accountId, rows: [], error: cause.message }); });
    return () => controller.abort();
  }, [accountId]);
  const rows = result.key === accountId ? result.rows : [];
  return <div className="st-field"><span>Licence type *</span><SearchableSelect label="Licence type" required disabled={disabled} value={rows.some(row => row.id === value) ? value : ""} onChange={onChange} loading={result.key !== accountId} error={result.error || (!rows.length && result.key === accountId ? "No available licences. Add inventory to the device account first." : undefined)} options={rows.map(row => ({ value: row.id, label: `${row.planName} · ${row.organisationName} · ${row.available} available · ${row.durationDays} days` }))} footer={<Link href="/app/settings/licences" target="_blank" rel="noopener">Manage licence inventory</Link>}/></div>;
}
