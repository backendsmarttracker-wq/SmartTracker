/**
 * Alert rule form model shared by the rules workspace and its tests. Mirrors the server's alert-rule validation:
 * the server remains the authority, this only stops avoidable round trips and never sends undefined or NaN.
 */
export type Schedule = { days: number[]; start: string; end: string };
export type Conditions = {
  speedKph?: number;
  minutes?: number;
  voltage?: number;
  percent?: number;
  geofenceIds?: string[];
  placeIds?: string[];
  schedule?: Schedule | null;
};
export type AlertRuleType = {
  type: string;
  label: string;
  category: string;
  severity?: string;
  conditionFields: string[];
  defaults?: Conditions | null;
  description?: string;
};
export type AlertRuleInput = {
  organisationId?: string;
  name: string;
  type: string;
  enabled: boolean;
  conditions: Conditions;
  vehicleIds: string[];
  notifyWeb: boolean;
  notifyEmail: boolean;
  emails: string[];
  cooldownMinutes: number;
};
export type AlertRule = AlertRuleInput & { id: string; organisationId: string; organisationName?: string; createdAt?: string; updatedAt?: string };

export const CATEGORY_ORDER = ["Driving", "Zones & places", "Ignition & movement", "Security & tamper", "Power & battery", "Device & signal", "Fuel & sensors", "Maintenance", "Video"];
export const DAYS = [
  { value: 1, short: "Mon" }, { value: 2, short: "Tue" }, { value: 3, short: "Wed" }, { value: 4, short: "Thu" },
  { value: 5, short: "Fri" }, { value: 6, short: "Sat" }, { value: 7, short: "Sun" },
];
export const NAME_MAX = 120;
export const EMAIL_MAX = 10;
export const COOLDOWN = { min: 0, max: 1440, fallback: 10 };

export type NumberField = "speedKph" | "minutes" | "voltage" | "percent";
export const NUMBER_FIELDS: NumberField[] = ["speedKph", "minutes", "voltage", "percent"];
export type NumberLimits = { label: string; unit: string; min: number; max: number; step: number; integer: boolean };

/** Ranges from the alert-rules contract; battery voltage depends on which battery the rule watches. */
export function numberLimits(field: NumberField, type: string): NumberLimits {
  switch (field) {
    case "speedKph": return { label: "Speed limit", unit: "km/h", min: 5, max: 300, step: 1, integer: true };
    case "minutes": return { label: type === "IDLE_EXCEEDED" ? "Idle longer than" : type === "DEVICE_OFFLINE" ? "Offline longer than" : "Lasting longer than", unit: "min", min: 1, max: 1440, step: 1, integer: true };
    case "voltage": return type === "LOW_INTERNAL_BATTERY"
      ? { label: "Alert below", unit: "V", min: 2, max: 5, step: 0.1, integer: false }
      : { label: "Alert below", unit: "V", min: 5, max: 60, step: 0.1, integer: false };
    case "percent": return { label: type === "FUEL_DRAINAGE" ? "Drop of at least" : "Alert below", unit: "%", min: 1, max: 100, step: 1, integer: true };
  }
}

export type RuleForm = {
  organisationId: string;
  name: string;
  /** False while the name still follows the chosen type's label. */
  nameEdited: boolean;
  type: string;
  enabled: boolean;
  speedKph: string;
  minutes: string;
  voltage: string;
  percent: string;
  geofenceIds: string[];
  placeIds: string[];
  scheduled: boolean;
  days: number[];
  start: string;
  end: string;
  vehicleIds: string[];
  notifyWeb: boolean;
  notifyEmail: boolean;
  emails: string[];
  cooldownMinutes: string;
};

export function emptyRuleForm(organisationId = ""): RuleForm {
  return {
    organisationId, name: "", nameEdited: false, type: "", enabled: true,
    speedKph: "", minutes: "", voltage: "", percent: "", geofenceIds: [], placeIds: [],
    scheduled: false, days: [1, 2, 3, 4, 5], start: "08:00", end: "18:00",
    vehicleIds: [], notifyWeb: true, notifyEmail: false, emails: [], cooldownMinutes: String(COOLDOWN.fallback),
  };
}

const numberText = (value: unknown) => typeof value === "number" && Number.isFinite(value) ? String(value) : "";
const ids = (value: unknown) => Array.isArray(value) ? [...new Set(value.map(String).map((item) => item.trim()).filter(Boolean))] : [];

/** Switching type resets the thresholds to that type's defaults and, until the user edits it, the name. */
export function applyRuleType(form: RuleForm, type: AlertRuleType | undefined): RuleForm {
  if (!type) return { ...form, type: "" };
  const defaults = type.defaults ?? {};
  const schedule = defaults.schedule;
  return {
    ...form,
    type: type.type,
    name: form.nameEdited ? form.name : type.label,
    speedKph: numberText(defaults.speedKph), minutes: numberText(defaults.minutes),
    voltage: numberText(defaults.voltage), percent: numberText(defaults.percent),
    geofenceIds: ids(defaults.geofenceIds), placeIds: ids(defaults.placeIds),
    ...(schedule && Array.isArray(schedule.days) ? { scheduled: true, days: [...schedule.days], start: schedule.start, end: schedule.end } : {}),
  };
}

/** Form state for editing a rule; `copy` prepares a duplicate (new name, same settings). */
export function ruleToForm(rule: AlertRule, type: AlertRuleType | undefined, copy = false): RuleForm {
  const conditions = rule.conditions ?? {};
  const base = emptyRuleForm(rule.organisationId ?? "");
  const schedule = conditions.schedule;
  const name = copy ? `Copy of ${rule.name ?? ""}`.slice(0, NAME_MAX) : String(rule.name ?? "");
  return {
    ...base,
    name,
    nameEdited: copy || !type || name !== type.label,
    type: rule.type,
    enabled: copy ? true : rule.enabled !== false,
    speedKph: numberText(conditions.speedKph ?? type?.defaults?.speedKph),
    minutes: numberText(conditions.minutes ?? type?.defaults?.minutes),
    voltage: numberText(conditions.voltage ?? type?.defaults?.voltage),
    percent: numberText(conditions.percent ?? type?.defaults?.percent),
    geofenceIds: ids(conditions.geofenceIds), placeIds: ids(conditions.placeIds),
    ...(schedule && Array.isArray(schedule.days) ? { scheduled: true, days: [...schedule.days].sort((a, b) => a - b), start: String(schedule.start ?? ""), end: String(schedule.end ?? "") } : {}),
    vehicleIds: ids(rule.vehicleIds),
    notifyWeb: rule.notifyWeb !== false,
    notifyEmail: rule.notifyEmail === true,
    emails: ids(rule.emails),
    cooldownMinutes: numberText(rule.cooldownMinutes) || String(COOLDOWN.fallback),
  };
}

const LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
// Same address rule as the report recipients field (components/signature/recipients.ts).
const ADDRESS = new RegExp(`^[^\\s@"<>(),;:\\\\\\[\\]]{1,64}@${LABEL}(?:\\.${LABEL})*\\.(?:[A-Za-z]{2,63}|xn--[A-Za-z0-9-]{1,59})$`);
export const isEmail = (value: string) => value.length <= 254 && ADDRESS.test(value);
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const isUuid = (value: string) => UUID.test(value);
const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

/** Parses a typed number strictly: blanks, "1e3", "12abc" and out-of-range values are rejected. */
export function parseNumber(text: string, limits: { min: number; max: number; integer: boolean }): number | null {
  const trimmed = text.trim();
  if (!/^-?\d+(\.\d+)?$/.test(trimmed)) return null;
  const value = Number(trimmed);
  if (!Number.isFinite(value) || value < limits.min || value > limits.max) return null;
  if (limits.integer && !Number.isInteger(value)) return null;
  return value;
}

export type RuleErrors = Partial<Record<"organisationId" | "name" | "type" | NumberField | "schedule" | "vehicleIds" | "emails" | "cooldownMinutes", string>>;

export function validateRuleForm(form: RuleForm, type: AlertRuleType | undefined, options: { requireOrganisation: boolean }): RuleErrors {
  const errors: RuleErrors = {};
  if (options.requireOrganisation && !isUuid(form.organisationId.trim())) errors.organisationId = "Choose the account this rule belongs to.";
  const name = form.name.trim();
  if (!name) errors.name = "Enter a rule name.";
  else if (name.length > NAME_MAX) errors.name = `Use at most ${NAME_MAX} characters for the name.`;
  if (!type) errors.type = "Choose an alert type.";
  const fields = type?.conditionFields ?? [];
  for (const field of NUMBER_FIELDS) {
    if (!fields.includes(field)) continue;
    const limits = numberLimits(field, form.type);
    if (parseNumber(form[field], limits) === null)
      errors[field] = `${limits.label} must be ${limits.integer ? "a whole number" : "a number"} from ${limits.min} to ${limits.max} ${limits.unit}.`;
  }
  if (form.scheduled && fields.includes("schedule")) {
    if (!form.days.length) errors.schedule = "Choose at least one day, or switch the schedule to always.";
    else if (form.days.some((day) => !Number.isInteger(day) || day < 1 || day > 7)) errors.schedule = "Choose valid days.";
    else if (!TIME.test(form.start) || !TIME.test(form.end)) errors.schedule = "Enter start and end times as HH:mm.";
    else if (form.start === form.end) errors.schedule = "Start and end times must differ.";
  }
  if (form.vehicleIds.some((id) => !isUuid(id))) errors.vehicleIds = "Choose vehicles from the list.";
  const emails = form.emails.map((email) => email.trim()).filter(Boolean);
  if (emails.length > EMAIL_MAX) errors.emails = `Add at most ${EMAIL_MAX} email recipients.`;
  else {
    const invalid = emails.find((email) => !isEmail(email));
    if (invalid) errors.emails = `${invalid} is not a valid email address.`;
  }
  const cooldown = parseNumber(form.cooldownMinutes, { min: COOLDOWN.min, max: COOLDOWN.max, integer: true });
  if (cooldown === null) errors.cooldownMinutes = `Cooldown must be a whole number of minutes from ${COOLDOWN.min} to ${COOLDOWN.max}.`;
  return errors;
}

/** Builds the request body. Only the fields the type uses are sent; every value is defined and typed. */
export function buildRuleInput(form: RuleForm, type: AlertRuleType, options: { includeOrganisation: boolean }): AlertRuleInput {
  const fields = type.conditionFields ?? [];
  const conditions: Conditions = {};
  for (const field of NUMBER_FIELDS) {
    if (!fields.includes(field)) continue;
    const limits = numberLimits(field, type.type);
    const value = parseNumber(form[field], limits);
    if (value !== null) conditions[field] = value;
  }
  if (fields.includes("geofenceIds")) conditions.geofenceIds = ids(form.geofenceIds).filter(isUuid);
  if (fields.includes("placeIds")) conditions.placeIds = ids(form.placeIds).filter(isUuid);
  if (fields.includes("schedule")) conditions.schedule = form.scheduled
    ? { days: [...new Set(form.days)].filter((day) => Number.isInteger(day) && day >= 1 && day <= 7).sort((a, b) => a - b), start: form.start, end: form.end }
    : null;
  const seen = new Set<string>();
  const emails = form.emails.map((email) => email.trim()).filter((email) => {
    const key = email.toLowerCase();
    if (!email || seen.has(key)) return false;
    seen.add(key);
    return true;
  });
  const cooldown = parseNumber(form.cooldownMinutes, { min: COOLDOWN.min, max: COOLDOWN.max, integer: true });
  const organisationId = form.organisationId.trim();
  return {
    ...(options.includeOrganisation && organisationId ? { organisationId } : {}),
    name: form.name.trim(),
    type: type.type,
    enabled: form.enabled,
    conditions,
    vehicleIds: ids(form.vehicleIds).filter(isUuid),
    notifyWeb: form.notifyWeb,
    notifyEmail: form.notifyEmail,
    emails,
    cooldownMinutes: cooldown ?? COOLDOWN.fallback,
  };
}

/** The server's message (which names the field) or field details, else the fallback. */
export function serverMessage(body: unknown, fallback: string): string {
  if (!body || typeof body !== "object") return fallback;
  const value = body as { message?: unknown; details?: unknown; errors?: unknown };
  if (value.details && typeof value.details === "object") {
    const text = Object.entries(value.details as Record<string, unknown>).map(([field, message]) => `${field}: ${String(message)}`).join(" ");
    if (text) return text;
  }
  return typeof value.message === "string" && value.message.trim() ? value.message : fallback;
}

export function groupTypes(types: AlertRuleType[]): { category: string; types: AlertRuleType[] }[] {
  const groups = new Map<string, AlertRuleType[]>();
  for (const type of types) groups.set(type.category || "Other", [...(groups.get(type.category || "Other") ?? []), type]);
  const rank = (category: string) => { const index = CATEGORY_ORDER.indexOf(category); return index < 0 ? CATEGORY_ORDER.length : index; };
  return [...groups.entries()].sort((a, b) => rank(a[0]) - rank(b[0]) || a[0].localeCompare(b[0]))
    .map(([category, list]) => ({ category, types: [...list].sort((a, b) => a.label.localeCompare(b.label)) }));
}

export function thresholdText(rule: Pick<AlertRule, "type" | "conditions">): string {
  const conditions = rule.conditions ?? {};
  const parts: string[] = [];
  for (const field of NUMBER_FIELDS) {
    const value = conditions[field];
    if (typeof value !== "number" || !Number.isFinite(value)) continue;
    const sign = field === "voltage" || (field === "percent" && rule.type !== "FUEL_DRAINAGE") ? "<" : field === "percent" ? "≥" : ">";
    parts.push(`${sign} ${value} ${numberLimits(field, rule.type).unit}`);
  }
  const schedule = conditions.schedule;
  if (schedule && schedule.days?.length) {
    const days = schedule.days.length === 7 ? "Daily" : schedule.days.map((day) => DAYS.find((item) => item.value === day)?.short ?? "").filter(Boolean).join(", ");
    parts.push(`${days} ${schedule.start}–${schedule.end}`);
  }
  return parts.join(" · ") || "—";
}

export function channelsText(rule: Pick<AlertRule, "notifyWeb" | "notifyEmail" | "emails">): string {
  const parts: string[] = [];
  if (rule.notifyWeb) parts.push("In-app");
  if (rule.notifyEmail) parts.push(rule.emails?.length ? `Email (+${rule.emails.length})` : "Email");
  return parts.join(", ") || "Feed only";
}

export function scopeText(rule: Pick<AlertRule, "vehicleIds">): string {
  const count = rule.vehicleIds?.length ?? 0;
  return count === 0 ? "All vehicles" : `${count} vehicle${count === 1 ? "" : "s"}`;
}

export function zonesText(rule: Pick<AlertRule, "conditions">, type: AlertRuleType | undefined): string {
  const fields = type?.conditionFields ?? [];
  const conditions = rule.conditions ?? {};
  if (fields.includes("geofenceIds")) { const count = conditions.geofenceIds?.length ?? 0; return count ? `${count} geofence${count === 1 ? "" : "s"}` : "All geofences"; }
  if (fields.includes("placeIds")) { const count = conditions.placeIds?.length ?? 0; return count ? `${count} place${count === 1 ? "" : "s"}` : "All places"; }
  return "—";
}
