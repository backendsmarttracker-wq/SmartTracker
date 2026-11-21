"use client";
import type { WorkspaceAccount } from "@/components/signature/WorkspaceContext";

/**
 * Non-sensitive profile cache so the workspace renders instantly on hard navigations and revalidates
 * in the background. Holds no tokens or contact details: only what the frame needs to draw navigation
 * and gate modules. The server still authorises every request.
 */
export type SessionMode = "client" | "admin";
type CachedProfile = Pick<WorkspaceAccount, "id" | "displayName" | "roles" | "moduleAccess" | "demo" | "organisationId" | "organisationName">;
const storageKey = (mode: SessionMode) => `st-profile:${mode}`;
const listeners = new Set<() => void>();
/** Last raw value per mode, so snapshots keep a stable identity until the profile really changes. */
const memory = new Map<SessionMode, { raw: string | null; value: WorkspaceAccount | null }>();

function stableJson(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(stableJson).join(",")}]`;
  if (value && typeof value === "object")
    return `{${Object.keys(value as Record<string, unknown>)
      .filter((key) => (value as Record<string, unknown>)[key] !== undefined)
      .sort()
      .map((key) => `${JSON.stringify(key)}:${stableJson((value as Record<string, unknown>)[key])}`)
      .join(",")}}`;
  return JSON.stringify(value ?? null);
}

function sanitise(account: WorkspaceAccount): CachedProfile {
  return {
    id: account.id,
    displayName: account.displayName,
    roles: [...account.roles],
    moduleAccess: account.moduleAccess,
    demo: account.demo === true,
    organisationId: account.organisationId,
    organisationName: account.organisationName,
  };
}

function parse(raw: string | null): WorkspaceAccount | null {
  if (!raw) return null;
  try {
    const data = JSON.parse(raw);
    if (!data || typeof data.id !== "string" || !data.id || !Array.isArray(data.roles)) return null;
    return {
      id: data.id,
      displayName: typeof data.displayName === "string" ? data.displayName : "Account",
      email: "",
      roles: data.roles.map(String),
      moduleAccess: data.moduleAccess && typeof data.moduleAccess === "object" ? data.moduleAccess : undefined,
      demo: data.demo === true,
      ...(data.organisationId ? { organisationId: String(data.organisationId) } : {}),
      ...(data.organisationName ? { organisationName: String(data.organisationName) } : {}),
    };
  } catch {
    return null;
  }
}

function emit() {
  for (const listener of listeners) listener();
}

export function subscribeSessionProfile(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** Cached profile for this tab; null on the server or when nothing (valid) is stored. */
export function readSessionProfile(mode: SessionMode): WorkspaceAccount | null {
  const held = memory.get(mode);
  let raw: string | null = held?.raw ?? null;
  try {
    raw = sessionStorage.getItem(storageKey(mode));
  } catch {
    /* Storage blocked: keep whatever this page already verified. */
    return held?.value ?? null;
  }
  if (held && held.raw === raw) return held.value;
  const value = parse(raw);
  memory.set(mode, { raw, value });
  return value;
}

/** True when two profiles carry the same data (key order independent). */
export function sameProfile(left: WorkspaceAccount | null, right: WorkspaceAccount | null) {
  return stableJson(left) === stableJson(right);
}

/** Stores a freshly verified profile; listeners only hear about it when the cached data changed. */
export function writeSessionProfile(mode: SessionMode, account: WorkspaceAccount) {
  const raw = stableJson(sanitise(account));
  if (memory.get(mode)?.raw === raw) return;
  try {
    sessionStorage.setItem(storageKey(mode), raw);
  } catch {
    /* The profile still lives for this page view. */
  }
  memory.set(mode, { raw, value: parse(raw) });
  emit();
}

export function clearSessionProfile() {
  memory.clear();
  try {
    sessionStorage.removeItem(storageKey("client"));
    sessionStorage.removeItem(storageKey("admin"));
  } catch {
    /* Nothing to clear. */
  }
  emit();
}
