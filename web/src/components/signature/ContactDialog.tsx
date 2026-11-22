"use client";
import { useState, type FormEvent } from "react";
import { FiX } from "react-icons/fi";
import Modal from "./Modal";
import AccountPicker from "./AccountPicker";
import { isEmail } from "./recipients";

export type Contact = { id: string; name: string; email: string; company?: string | null; jobTitle?: string | null; phone?: string | null; organisationId: string; organisationName?: string | null; version: number };
type Draft = { name: string; email: string; company: string; jobTitle: string; phone: string; organisationId: string };

/** Add or edit one report contact. Accounts are chosen only by people who manage several (or no own) accounts. */
export default function ContactDialog({ area, contact, initial, chooseAccount, defaultAccount, onClose, onSaved }: {
  area: string; contact?: Contact | null; initial?: { email?: string; name?: string }; chooseAccount: boolean; defaultAccount?: string | null;
  onClose: () => void; onSaved: (contact: Contact) => void;
}) {
  const [draft, setDraft] = useState<Draft>({ name: contact?.name ?? initial?.name ?? "", email: contact?.email ?? initial?.email ?? "", company: contact?.company ?? "", jobTitle: contact?.jobTitle ?? "", phone: contact?.phone ?? "", organisationId: contact?.organisationId ?? defaultAccount ?? "" });
  const [saving, setSaving] = useState(false), [error, setError] = useState("");
  const field = (key: keyof Draft, value: string) => setDraft((current) => ({ ...current, [key]: value }));
  const emailInvalid = Boolean(draft.email.trim()) && !isEmail(draft.email.trim());
  async function save(event: FormEvent) {
    event.preventDefault();
    if (saving) return;
    if (emailInvalid) { setError("Enter a valid email address."); return; }
    if (!contact && chooseAccount && !draft.organisationId) { setError("Choose the account this contact belongs to."); return; }
    setSaving(true); setError("");
    try {
      const response = await fetch(`/api/report-schedules/contacts${contact ? `/${contact.id}` : ""}?area=${area}`, {
        method: contact ? "PUT" : "POST", headers: { "content-type": "application/json" },
        body: JSON.stringify({ name: draft.name, email: draft.email.trim(), company: draft.company, jobTitle: draft.jobTitle, phone: draft.phone, organisationId: contact ? contact.organisationId : draft.organisationId || null, version: contact?.version }),
      });
      const body = await response.json().catch(() => null);
      if (!response.ok) throw Error(body?.message ?? "The contact could not be saved.");
      onSaved(body as Contact);
    } catch (cause) { setError(cause instanceof Error ? cause.message : "The contact could not be saved."); }
    finally { setSaving(false); }
  }
  const title = contact ? "Edit contact" : "Add contact";
  return <Modal title={title} size="sm" busy={saving} onClose={onClose}>
    <form onSubmit={save}>
      <header><h2>{title}</h2><button type="button" className="st-icon-button" aria-label="Close contact form" disabled={saving} onClick={onClose}><FiX /></button></header>
      <div className="st-dialog-body st-form-stack">
        {error && <p className="st-error" role="alert">{error}</p>}
        <label className="st-field"><span>Name</span><input autoFocus required maxLength={200} className="st-input" value={draft.name} onChange={(event) => field("name", event.target.value)} /></label>
        <label className="st-field"><span>Email</span><input type="email" required maxLength={254} className="st-input" value={draft.email} aria-invalid={emailInvalid} aria-describedby={emailInvalid ? "contact-email-error" : undefined} onChange={(event) => field("email", event.target.value)} />{emailInvalid && <small id="contact-email-error" className="st-error">Enter a valid email address.</small>}</label>
        <label className="st-field"><span>Company</span><input maxLength={200} className="st-input" value={draft.company} onChange={(event) => field("company", event.target.value)} /></label>
        <label className="st-field"><span>Role</span><input maxLength={120} className="st-input" value={draft.jobTitle} onChange={(event) => field("jobTitle", event.target.value)} placeholder="e.g. Finance controller" /></label>
        <label className="st-field"><span>Phone</span><input type="tel" maxLength={40} className="st-input" value={draft.phone} onChange={(event) => field("phone", event.target.value)} /></label>
        {chooseAccount && !contact && <div className="st-field"><span>Account</span><AccountPicker endpoint="/api/accounts" label="Contact account" value={draft.organisationId} required disabled={saving} onChange={(id) => field("organisationId", id)} /></div>}
        {contact?.organisationName && <p className="st-field"><small>Account: {contact.organisationName}</small></p>}
      </div>
      <footer><button type="button" className="st-button" disabled={saving} onClick={onClose}>Cancel</button><button className="st-button st-primary" disabled={saving}>{saving ? "Saving…" : "Save contact"}</button></footer>
    </form>
  </Modal>;
}
