"use client";
import { useEffect, useMemo, useRef, useState, type FormEvent, type KeyboardEvent } from "react";
import { FiX } from "react-icons/fi";
import Modal from "./Modal";
import AccountPicker from "./AccountPicker";
import { MultiSearchableSelect, type SelectOption } from "./SearchableSelect";
import { vehicleName, type DataRow } from "./data";
import registration from "./RegistrationForms.module.css";
import styles from "./AlertRules.module.css";
import {
  applyRuleType, buildRuleInput, COOLDOWN, DAYS, EMAIL_MAX, emptyRuleForm, groupTypes, isEmail, NAME_MAX, NUMBER_FIELDS,
  numberLimits, ruleToForm, serverMessage, validateRuleForm,
  type AlertRule, type AlertRuleType, type RuleErrors, type RuleForm,
} from "@/lib/alertRules";

export type RuleDialogMode = { kind: "create" } | { kind: "edit"; rule: AlertRule } | { kind: "copy"; rule: AlertRule };
const VEHICLE_LIMIT = 500;

type Zone = { id: string; name: string; organisationId?: string };
const zoneRows = (data: unknown): Zone[] => (Array.isArray(data) ? data : Array.isArray((data as { content?: unknown })?.content) ? (data as { content: unknown[] }).content : [])
  .filter((row): row is DataRow => Boolean(row) && typeof row === "object" && typeof (row as DataRow).id === "string")
  .map((row) => ({ id: String(row.id), name: String(row.name ?? "Unnamed"), ...(row.organisationId ? { organisationId: String(row.organisationId) } : {}) }));

function Switch({ checked, onChange, label, disabled }: { checked: boolean; onChange: (value: boolean) => void; label: string; disabled?: boolean }) {
  return <button type="button" role="switch" aria-label={label} aria-checked={checked} disabled={disabled} className={styles.switch} onClick={() => onChange(!checked)} />;
}

/**
 * Create, edit or duplicate an alert rule. Types, labels, categories and defaults come from the server; the form
 * shows only the conditions the chosen type uses.
 */
export default function AlertRuleDialog({ mode, types, typesError, chooseAccount, defaultOrganisationId, ownOrganisationId, onClose, onSaved }: {
  mode: RuleDialogMode; types: AlertRuleType[]; typesError?: string; chooseAccount: boolean; defaultOrganisationId: string;
  ownOrganisationId?: string; onClose: () => void; onSaved: (rule: AlertRule) => void;
}) {
  const editing = mode.kind === "edit";
  const [form, setForm] = useState<RuleForm>(() => mode.kind === "create"
    ? emptyRuleForm(defaultOrganisationId)
    : ruleToForm(mode.rule, types.find((type) => type.type === mode.rule.type), mode.kind === "copy"));
  const [errors, setErrors] = useState<RuleErrors>({});
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [emailText, setEmailText] = useState("");
  const submitting = useRef(false);
  const type = types.find((item) => item.type === form.type);
  const fields = type?.conditionFields ?? [];
  const groups = useMemo(() => groupTypes(types), [types]);
  const organisationId = form.organisationId || ownOrganisationId || "";
  const set = <K extends keyof RuleForm>(key: K, value: RuleForm[K]) => setForm((current) => ({ ...current, [key]: value }));

  // Geofences and places of the chosen account (both lists are small and account-scoped on the server).
  const [zones, setZones] = useState<{ geofences: Zone[]; places: Zone[]; error: string; loaded: boolean }>({ geofences: [], places: [], error: "", loaded: false });
  const needsGeofences = fields.includes("geofenceIds"), needsPlaces = fields.includes("placeIds");
  useEffect(() => {
    if (zones.loaded || (!needsGeofences && !needsPlaces)) return;
    const controller = new AbortController();
    Promise.all([fetch("/api/geofences", { signal: controller.signal, cache: "no-store" }), fetch("/api/places", { signal: controller.signal, cache: "no-store" })])
      .then(async ([geofences, places]) => {
        const [g, p] = await Promise.all([geofences.ok ? geofences.json().catch(() => []) : [], places.ok ? places.json().catch(() => []) : []]);
        if (!controller.signal.aborted) setZones({ geofences: zoneRows(g), places: zoneRows(p), error: geofences.ok && places.ok ? "" : "Some zones could not be loaded.", loaded: true });
      })
      .catch(() => { if (!controller.signal.aborted) setZones({ geofences: [], places: [], error: "Zones could not be loaded.", loaded: true }); });
    return () => controller.abort();
  }, [needsGeofences, needsPlaces, zones.loaded]);
  // Geofence rows carry no account id: the server lists the signed-in user's own account only.
  const geofencesForAccount = !organisationId || organisationId === ownOrganisationId;
  const geofenceOptions: SelectOption[] = geofencesForAccount ? zones.geofences.filter((zone) => !zone.organisationId || zone.organisationId === organisationId).map((zone) => ({ value: zone.id, label: zone.name })) : [];
  const placeOptions: SelectOption[] = zones.places.filter((place) => !organisationId || !place.organisationId || place.organisationId === organisationId).map((place) => ({ value: place.id, label: place.name }));

  // Vehicles: searchable server list for the chosen account; names of already chosen vehicles are resolved once.
  const [vehicleSearch, setVehicleSearch] = useState("");
  const [vehicles, setVehicles] = useState<{ key: string; options: SelectOption[]; error: string }>({ key: "", options: [], error: "" });
  const [vehicleNames, setVehicleNames] = useState<Record<string, string>>({});
  const vehicleKey = `${organisationId}:${vehicleSearch}`;
  useEffect(() => {
    const controller = new AbortController();
    const timer = setTimeout(() => {
      const params = new URLSearchParams({ search: vehicleSearch, limit: "50", kind: "vehicles" });
      if (organisationId) params.append("organisationId", organisationId);
      fetch(`/api/directory/control/devices?${params}`, { signal: controller.signal, cache: "no-store" }).then(async (response) => {
        const data = await response.json().catch(() => null);
        if (!response.ok) throw Error(data?.message ?? "Vehicles could not be loaded.");
        const rows: DataRow[] = Array.isArray(data?.content) ? data.content : [];
        const options = rows.filter((row) => typeof row.id === "string" && (!organisationId || !row.organisationId || String(row.organisationId) === organisationId))
          .map((row) => ({ value: String(row.id), label: `${vehicleName(row)}${row.imei ? ` · ${String(row.imei)}` : ""}` }));
        if (!controller.signal.aborted) {
          setVehicles({ key: vehicleKey, options, error: "" });
          setVehicleNames((current) => ({ ...current, ...Object.fromEntries(options.map((option) => [option.value, option.label])) }));
        }
      }).catch((cause) => { if (!controller.signal.aborted) setVehicles({ key: vehicleKey, options: [], error: cause instanceof Error ? cause.message : "Vehicles could not be loaded." }); });
    }, vehicleSearch ? 200 : 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [vehicleKey, vehicleSearch, organisationId]);
  const [initialVehicles] = useState(form.vehicleIds);
  useEffect(() => {
    const missing = initialVehicles.slice(0, 50);
    if (!missing.length) return;
    const controller = new AbortController();
    void Promise.all(missing.map((id) => fetch(`/api/directory/control/devices/${encodeURIComponent(id)}`, { signal: controller.signal, cache: "no-store" })
      .then(async (response) => response.ok ? [id, vehicleName(await response.json())] as const : [id, "Vehicle unavailable"] as const)
      .catch(() => [id, "Vehicle unavailable"] as const)))
      .then((entries) => { if (!controller.signal.aborted) setVehicleNames((current) => ({ ...Object.fromEntries(entries), ...current })); });
    return () => controller.abort();
  }, [initialVehicles]);

  function chooseType(value: string) {
    setForm((current) => applyRuleType(current, types.find((item) => item.type === value)));
    setErrors({});
  }
  function chooseAccountId(id: string) {
    // Vehicles, geofences and places belong to one account; a new account starts from "all".
    setForm((current) => current.organisationId === id ? current : { ...current, organisationId: id, vehicleIds: [], geofenceIds: [], placeIds: [] });
  }
  function addEmails(text: string) {
    const parts = text.split(/[\s,;]+/).map((part) => part.trim().replace(/^mailto:/i, "")).filter(Boolean);
    if (!parts.length) { setEmailText(""); return; }
    const invalid = parts.find((part) => !isEmail(part));
    if (invalid) { setErrors((current) => ({ ...current, emails: `${invalid} is not a valid email address.` })); return; }
    const next = [...form.emails];
    for (const part of parts) if (!next.some((email) => email.toLowerCase() === part.toLowerCase())) next.push(part);
    if (next.length > EMAIL_MAX) { setErrors((current) => ({ ...current, emails: `Add at most ${EMAIL_MAX} email recipients.` })); return; }
    set("emails", next);
    setEmailText("");
    setErrors((current) => ({ ...current, emails: undefined }));
  }
  function emailKey(event: KeyboardEvent<HTMLInputElement>) {
    if ((event.key === "Enter" || event.key === "," || event.key === ";") && emailText.trim()) { event.preventDefault(); addEmails(emailText); }
    else if (event.key === "Backspace" && !emailText && form.emails.length) set("emails", form.emails.slice(0, -1));
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy || submitting.current) return;
    // A recipient still being typed counts: add it (or show why it cannot be added) before saving.
    const pending = emailText.trim();
    let candidate = form;
    if (pending) {
      const parts = pending.split(/[\s,;]+/).filter(Boolean);
      const invalid = parts.find((part) => !isEmail(part));
      if (invalid) { setErrors({ emails: `${invalid} is not a valid email address.` }); setError("Fix the highlighted fields."); return; }
      candidate = { ...form, emails: [...form.emails, ...parts.filter((part) => !form.emails.some((email) => email.toLowerCase() === part.toLowerCase()))] };
      setForm(candidate); setEmailText("");
    }
    const found = validateRuleForm(candidate, type, { requireOrganisation: chooseAccount && !editing });
    setErrors(found);
    if (Object.keys(found).length || !type) { setError("Fix the highlighted fields."); return; }
    const body = buildRuleInput(candidate, type, { includeOrganisation: chooseAccount && !editing });
    submitting.current = true; setBusy(true); setError("");
    try {
      const response = await fetch(mode.kind === "edit" ? `/api/alert-rules/${encodeURIComponent(mode.rule.id)}` : "/api/alert-rules", {
        method: editing ? "PUT" : "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(body),
      });
      const data = await response.json().catch(() => null);
      if (!response.ok) { setError(serverMessage(data, "The alert rule could not be saved.")); return; }
      onSaved(data as AlertRule);
    } catch {
      setError("The alert rule could not be saved. Check your connection.");
    } finally {
      submitting.current = false; setBusy(false);
    }
  }

  const title = editing ? "Edit alert rule" : mode.kind === "copy" ? "Duplicate alert rule" : "New alert rule";
  const fieldError = (key: keyof RuleErrors) => errors[key] ? <small className={styles.fieldError} role="alert">{errors[key]}</small> : null;
  const invalid = (key: keyof RuleErrors) => errors[key] ? styles.invalid : undefined;
  const unknownType = form.type && !type;
  return <Modal title={title} size="md" busy={busy} onClose={onClose} className={`${registration.shell} ${styles.wide}`}>
    <form onSubmit={submit} noValidate>
      <header>
        <div><h2>{title}</h2><p>{type ? `${type.category} · ${type.label}` : "Choose what should raise an alert and who is told."}</p></div>
        <button type="button" className="st-icon-button" aria-label="Close" onClick={onClose} disabled={busy}><FiX /></button>
      </header>
      <div className="st-dialog-body">
        {error && <p className="st-error" role="alert">{error}</p>}
        {typesError && <p className="st-error" role="alert">{typesError}</p>}
        <section className={registration.section}>
          <h3>Rule</h3>
          <div className={registration.grid}>
            {chooseAccount && <div className={`${registration.field} ${registration.wide}`}>
              <span>Account *</span>
              <AccountPicker compact endpoint="/api/accounts" label="Account" emptyLabel="Choose an account" required disabled={busy || editing} value={form.organisationId} onChange={(id) => chooseAccountId(id)} />
              {editing && <small>A rule stays in its account. Duplicate it to use it in another account.</small>}
              {fieldError("organisationId")}
            </div>}
            <label className={registration.wide}>Alert type *
              <select value={form.type} disabled={busy || !types.length} aria-invalid={Boolean(errors.type)} className={invalid("type")} onChange={(event) => chooseType(event.target.value)}>
                <option value="">{types.length ? "Choose an alert type…" : "Loading alert types…"}</option>
                {unknownType && <option value={form.type}>{form.type} (no longer available)</option>}
                {groups.map((group) => <optgroup key={group.category} label={group.category}>{group.types.map((item) => <option key={item.type} value={item.type}>{item.label}</option>)}</optgroup>)}
              </select>
              {type?.description && <span className={styles.description}>{type.description}</span>}
              {fieldError("type")}
            </label>
            <label className={registration.wide}>Name *
              <input value={form.name} maxLength={NAME_MAX} disabled={busy} aria-invalid={Boolean(errors.name)} className={invalid("name")} placeholder="Named after the alert type"
                onChange={(event) => { const value = event.target.value; setForm((current) => ({ ...current, name: value, nameEdited: value.trim() !== "" })); }} />
              {fieldError("name")}
            </label>
            {NUMBER_FIELDS.filter((field) => fields.includes(field)).map((field) => {
              const limits = numberLimits(field, form.type);
              return <label key={field}>{limits.label} ({limits.unit}) *
                <input type="number" inputMode={limits.integer ? "numeric" : "decimal"} min={limits.min} max={limits.max} step={limits.step} value={form[field]} disabled={busy}
                  aria-invalid={Boolean(errors[field])} className={invalid(field)} onChange={(event) => set(field, event.target.value)} />
                {errors[field] ? fieldError(field) : <small>{limits.min}–{limits.max} {limits.unit}</small>}
              </label>;
            })}
          </div>
          {needsGeofences && <div className={registration.field}>
            <span>Geofences</span>
            <MultiSearchableSelect label="Geofences" placeholder="All geofences" values={form.geofenceIds} disabled={busy} loading={!zones.loaded} error={zones.error || undefined}
              options={geofenceOptions} selectedLabels={Object.fromEntries(zones.geofences.map((zone) => [zone.id, zone.name]))} onChange={(values) => set("geofenceIds", values)} />
            <small>{geofencesForAccount ? "Leave empty to watch every geofence in the account." : "Geofences of this account can be chosen by its own users. Leave empty to watch all of them."}</small>
          </div>}
          {needsPlaces && <div className={registration.field}>
            <span>Places (POIs)</span>
            <MultiSearchableSelect label="Places" placeholder="All places" values={form.placeIds} disabled={busy} loading={!zones.loaded} error={zones.error || undefined}
              options={placeOptions} selectedLabels={Object.fromEntries(zones.places.map((place) => [place.id, place.name]))} onChange={(values) => set("placeIds", values)} />
            <small>Leave empty to watch every place in the account.</small>
          </div>}
        </section>
        <section className={registration.section}>
          <h3>Vehicles</h3>
          <div className={registration.field}>
            <MultiSearchableSelect label="Vehicles" placeholder="All vehicles in the account" values={form.vehicleIds} disabled={busy || (chooseAccount && !form.organisationId)} max={VEHICLE_LIMIT}
              loading={vehicles.key !== vehicleKey} error={vehicles.error || undefined} options={vehicles.key === vehicleKey ? vehicles.options : []} selectedLabels={vehicleNames}
              onSearch={setVehicleSearch} onChange={(values) => set("vehicleIds", values)} />
            {errors.vehicleIds ? fieldError("vehicleIds") : <small>{chooseAccount && !form.organisationId ? "Choose the account first." : "Leave empty to apply the rule to every vehicle, including ones added later."}</small>}
          </div>
        </section>
        {fields.includes("schedule") && <section className={registration.section}>
          <h3>Schedule</h3>
          <div className={styles.segmented} role="group" aria-label="Schedule">
            <button type="button" aria-pressed={!form.scheduled} disabled={busy} onClick={() => set("scheduled", false)}>Always</button>
            <button type="button" aria-pressed={form.scheduled} disabled={busy} onClick={() => set("scheduled", true)}>Selected days and times</button>
          </div>
          {form.scheduled && <>
            <div className={styles.days} role="group" aria-label="Days">
              {DAYS.map((day) => <button key={day.value} type="button" className={styles.day} disabled={busy} aria-pressed={form.days.includes(day.value)}
                onClick={() => set("days", form.days.includes(day.value) ? form.days.filter((value) => value !== day.value) : [...form.days, day.value].sort((a, b) => a - b))}>{day.short}</button>)}
            </div>
            <div className={registration.grid}>
              <label>From<input type="time" value={form.start} disabled={busy} required onChange={(event) => set("start", event.target.value)} /></label>
              <label>Until<input type="time" value={form.end} disabled={busy} required onChange={(event) => set("end", event.target.value)} /></label>
            </div>
            {errors.schedule ? fieldError("schedule") : <small>An end time earlier than the start runs overnight. Times use the account time zone.</small>}
          </>}
        </section>}
        <section className={registration.section}>
          <h3>Notifications</h3>
          <label className={styles.switchRow}><span>In-app notification<small>Toast, bell and sound for people watching this account.</small></span><Switch label="In-app notification" checked={form.notifyWeb} disabled={busy} onChange={(value) => set("notifyWeb", value)} /></label>
          <label className={styles.switchRow}><span>Email<small>Sent to the account&apos;s alert recipients and the addresses below.</small></span><Switch label="Email" checked={form.notifyEmail} disabled={busy} onChange={(value) => set("notifyEmail", value)} /></label>
          {form.notifyEmail && <div className={registration.field}>
            <span>Extra email recipients ({form.emails.length}/{EMAIL_MAX})</span>
            <div className={`${styles.chipBox} ${invalid("emails") ?? ""}`}>
              {form.emails.map((email) => <span key={email} className={styles.chip}><span>{email}</span><button type="button" disabled={busy} aria-label={`Remove ${email}`} onClick={() => set("emails", form.emails.filter((item) => item !== email))}><FiX aria-hidden="true" /></button></span>)}
              <input type="email" inputMode="email" autoComplete="off" spellCheck={false} aria-label="Add email recipient" aria-invalid={Boolean(errors.emails)} disabled={busy || form.emails.length >= EMAIL_MAX}
                placeholder={form.emails.length >= EMAIL_MAX ? "Recipient limit reached" : "name@example.com, press Enter"} value={emailText}
                onChange={(event) => { setEmailText(event.target.value); if (errors.emails) setErrors((current) => ({ ...current, emails: undefined })); }}
                onKeyDown={emailKey} onBlur={() => { if (emailText.trim()) addEmails(emailText); }}
                onPaste={(event) => { const text = event.clipboardData.getData("text"); if (/[\s,;]/.test(text.trim())) { event.preventDefault(); addEmails(emailText + text); } }} />
            </div>
            {fieldError("emails")}
          </div>}
          <div className={registration.grid}>
            <label>Cooldown (minutes) *
              <input type="number" inputMode="numeric" min={COOLDOWN.min} max={COOLDOWN.max} step={1} value={form.cooldownMinutes} disabled={busy}
                aria-invalid={Boolean(errors.cooldownMinutes)} className={invalid("cooldownMinutes")} onChange={(event) => set("cooldownMinutes", event.target.value)} />
              {errors.cooldownMinutes ? fieldError("cooldownMinutes") : <small>Repeats for the same vehicle within this time are not raised again. 0 = no cooldown.</small>}
            </label>
          </div>
        </section>
      </div>
      <footer className={styles.foot}>
        <label className={styles.switchRow}><span>Enabled</span><Switch label="Rule enabled" checked={form.enabled} disabled={busy} onChange={(value) => set("enabled", value)} /></label>
        <div>
          <button type="button" className="st-button" onClick={onClose} disabled={busy}>Cancel</button>
          <button className="st-button st-primary" disabled={busy || !types.length}>{busy ? "Saving…" : editing ? "Save changes" : "Create rule"}</button>
        </div>
      </footer>
    </form>
  </Modal>;
}
