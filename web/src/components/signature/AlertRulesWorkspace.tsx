"use client";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useState } from "react";
import { FiPlus } from "react-icons/fi";
import PageHeader from "./PageHeader";
import DataTable, { type Column } from "./DataTable";
import ConfirmDialog from "./ConfirmDialog";
import AlertRuleDialog, { type RuleDialogMode } from "./AlertRuleDialog";
import { pageById } from "./navigation";
import { useWorkspace } from "./WorkspaceContext";
import { canManageDevices } from "./access";
import { textOf, type DataRow } from "./data";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { alertLabel } from "@/lib/alertLabel";
import { channelsText, groupTypes, scopeText, serverMessage, thresholdText, zonesText, type AlertRule, type AlertRuleType } from "@/lib/alertRules";
import styles from "./AlertRules.module.css";

const asRule = (row: DataRow) => row as unknown as AlertRule;

/** Control Center → Alerts → Rules: every alert type is raised only for accounts with an enabled rule. */
export default function AlertRulesWorkspace({ pageId = "alert-rules", initialCategory = "" }: { pageId?: string; initialCategory?: string }) {
  const page = pageById(pageId) ?? pageById("alert-rules")!;
  const { account, scope, tenants } = useWorkspace();
  const canWrite = canManageDevices(account) && !account.demo;
  const multiAccount = account.roles.includes("SUPER_ADMIN") || tenants.length > 1 || (scope?.length ?? 0) > 1;
  const [types, setTypes] = useState<AlertRuleType[]>([]);
  const [typesError, setTypesError] = useState("");
  const [category, setCategory] = useState(initialCategory);
  const [refresh, setRefresh] = useState(0);
  const [dialog, setDialog] = useState<RuleDialogMode | null>(null);
  const [deleting, setDeleting] = useState<AlertRule | null>(null);
  const [deleteBusy, setDeleteBusy] = useState(false);
  const [deleteError, setDeleteError] = useState("");
  const [enabled, setEnabled] = useState<Record<string, boolean>>({});
  const [toggling, setToggling] = useState<string[]>([]);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  useEffect(() => {
    const controller = new AbortController();
    fetch("/api/alert-rules/types", { signal: controller.signal, cache: "no-store" }).then(async (response) => {
      if (await redirectIfUnauthorized(response)) return;
      const data = await response.json().catch(() => null);
      if (!response.ok || !Array.isArray(data)) throw Error(serverMessage(data, "Alert types could not be loaded."));
      if (!controller.signal.aborted) { setTypes(data.filter((item) => item && typeof item.type === "string")); setTypesError(""); }
    }).catch((cause) => { if (!controller.signal.aborted && cause?.name !== "AbortError") setTypesError(cause instanceof Error ? cause.message : "Alert types could not be loaded."); });
    return () => controller.abort();
  }, []);
  useEffect(() => { if (!notice) return; const timer = setTimeout(() => setNotice(""), 4000); return () => clearTimeout(timer); }, [notice]);

  const typeMap = useMemo(() => new Map(types.map((type) => [type.type, type])), [types]);
  const categories = useMemo(() => groupTypes(types).map((group) => group.category), [types]);

  const toggle = useCallback(async (rule: AlertRule, next: boolean) => {
    setError("");
    setToggling((current) => [...current, rule.id]);
    setEnabled((current) => ({ ...current, [rule.id]: next }));
    try {
      const response = await fetch(`/api/alert-rules/${encodeURIComponent(rule.id)}/enabled`, { method: "PATCH", headers: { "content-type": "application/json" }, body: JSON.stringify({ enabled: next }) });
      const data = await response.json().catch(() => null);
      if (!response.ok) throw Error(serverMessage(data, `${rule.name} could not be ${next ? "enabled" : "disabled"}.`));
      setEnabled((current) => ({ ...current, [rule.id]: data?.enabled === undefined ? next : data.enabled === true }));
    } catch (cause) {
      setEnabled((current) => ({ ...current, [rule.id]: !next }));
      setError(cause instanceof Error ? cause.message : "The rule could not be updated.");
    } finally {
      setToggling((current) => current.filter((id) => id !== rule.id));
    }
  }, []);

  const columns = useMemo<Column[]>(() => {
    const isOn = (rule: AlertRule) => enabled[rule.id] ?? rule.enabled === true;
    // On/off first so it is always visible without scrolling; category is a filter, so it sits last.
    const list: Column[] = [
      { key: "enabled", label: "On", render: (row) => {
        const rule = asRule(row), on = isOn(rule);
        return <button type="button" role="switch" className={styles.switch} aria-checked={on} aria-label={`${on ? "Disable" : "Enable"} ${rule.name}`}
          title={canWrite ? undefined : "Only account administrators and fleet managers can change rules"}
          disabled={!canWrite || toggling.includes(rule.id)} onClick={() => void toggle(rule, !on)} />;
      } },
      { key: "name", label: "Name", render: (row) => <strong>{textOf(row.name)}</strong> },
      { key: "type", label: "Type", render: (row) => typeMap.get(String(row.type))?.label ?? alertLabel(row.type) },
    ];
    if (multiAccount) list.push({ key: "organisationName", label: "Account" });
    list.push(
      { key: "vehicleIds", label: "Vehicles", sortable: false, render: (row) => scopeText(asRule(row)) },
      { key: "zones", label: "Zones / places", sortable: false, render: (row) => zonesText(asRule(row), typeMap.get(String(row.type))) },
      { key: "conditions", label: "Threshold", sortable: false, render: (row) => thresholdText(asRule(row)) },
      { key: "channels", label: "Channels", sortable: false, render: (row) => channelsText(asRule(row)) },
      { key: "cooldownMinutes", label: "Cooldown", numeric: true, render: (row) => Number(row.cooldownMinutes) > 0 ? `${Number(row.cooldownMinutes)} min` : "None" },
      { key: "category", label: "Category", sortable: false, render: (row) => typeMap.get(String(row.type))?.category ?? "—" },
    );
    return list;
  }, [typeMap, multiAccount, enabled, toggling, canWrite, toggle]);
  const detailColumns = useMemo(() => columns.map((column) => column.key === "enabled"
    ? { ...column, render: (row: DataRow) => (enabled[String(row.id)] ?? row.enabled === true) ? "Enabled" : "Disabled" }
    : column), [columns, enabled]);

  async function remove() {
    if (!deleting || deleteBusy) return;
    setDeleteBusy(true); setDeleteError("");
    try {
      const response = await fetch(`/api/alert-rules/${encodeURIComponent(deleting.id)}`, { method: "DELETE" });
      if (!response.ok) { setDeleteError(serverMessage(await response.json().catch(() => null), "The rule could not be deleted.")); return; }
      setNotice(`${deleting.name} was deleted.`);
      setDeleting(null);
      setRefresh((value) => value + 1);
    } catch {
      setDeleteError("The rule could not be deleted. Check your connection.");
    } finally {
      setDeleteBusy(false);
    }
  }

  const singleScope = scope?.length === 1 ? scope[0] : "";
  const endpoint = singleScope ? `/api/alert-rules?organisationId=${encodeURIComponent(singleScope)}` : "/api/alert-rules";
  const defaultOrganisationId = singleScope || (multiAccount ? "" : account.organisationId ?? "");
  return <>
    <PageHeader page={page} onRefresh={() => setRefresh((value) => value + 1)} actions={<>
      <Link href="/app/alerts?view=preferences" className="st-button">My notification preferences</Link>
      {canWrite && <button type="button" className="st-button st-primary" disabled={!types.length} onClick={() => setDialog({ kind: "create" })}><FiPlus aria-hidden="true" />Add rule</button>}
    </>} />
    {typesError && <p className="st-error" role="alert">{typesError}</p>}
    {error && <p className="st-error" role="alert">{error}</p>}
    {notice && <p className={styles.notice} role="status">{notice}</p>}
    <DataTable
      id={pageId}
      endpoint={endpoint}
      columns={columns}
      detailColumns={detailColumns}
      scoped
      cacheReads={false}
      refreshKey={refresh}
      filterKey={category}
      rowFilter={category ? (row) => typeMap.get(String(row.type))?.category === category : undefined}
      filters={<label className={styles.filter}>Category
        <select value={category} onChange={(event) => setCategory(event.target.value)}>
          <option value="">All categories</option>
          {categories.map((item) => <option key={item} value={item}>{item}</option>)}
        </select>
      </label>}
      onEdit={canWrite ? (row) => setDialog({ kind: "edit", rule: asRule(row) }) : undefined}
      rowActions={canWrite ? (row) => [
        { label: "Duplicate", onClick: () => setDialog({ kind: "copy", rule: asRule(row) }) },
        { label: "Delete", destructive: true, onClick: () => { setDeleteError(""); setDeleting(asRule(row)); } },
      ] : undefined}
    />
    {dialog && <AlertRuleDialog
      key={dialog.kind === "create" ? "create" : `${dialog.kind}-${dialog.rule.id}`}
      mode={dialog} types={types} typesError={typesError || undefined} chooseAccount={multiAccount}
      defaultOrganisationId={defaultOrganisationId} ownOrganisationId={account.organisationId}
      onClose={() => setDialog(null)}
      onSaved={(rule) => {
        if (rule?.id) setEnabled((current) => ({ ...current, [rule.id]: rule.enabled === true }));
        setNotice(dialog.kind === "edit" ? `${rule?.name ?? "The rule"} was saved.` : `${rule?.name ?? "The rule"} was created.`);
        setDialog(null);
        setRefresh((value) => value + 1);
      }}
    />}
    <ConfirmDialog open={deleting !== null} title="Delete alert rule" busy={deleteBusy} busyLabel="Deleting…" error={deleteError || undefined} confirmLabel="Delete rule"
      message={deleting ? `Delete “${deleting.name}”? Alerts of this type stop being raised for the vehicles it covers unless another enabled rule matches.` : ""}
      onConfirm={() => void remove()} onClose={() => { if (!deleteBusy) setDeleting(null); }} />
  </>;
}
