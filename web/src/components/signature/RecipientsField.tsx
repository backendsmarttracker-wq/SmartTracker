"use client";
import { useEffect, useId, useMemo, useState, type ClipboardEvent, type KeyboardEvent } from "react";
import { FiAlertCircle, FiUser, FiUserPlus, FiUsers, FiX } from "react-icons/fi";
import { createPortal } from "react-dom";
import ContactDialog from "./ContactDialog";
import { emailKey, FIELD_LABEL, isEmail, parseAddresses, type RecipientField, type RecipientSuggestion } from "./recipients";
import styles from "./RecipientsField.module.css";

export type Recipients = Record<RecipientField, string[]>;
type Known = Record<string, { name: string; type: RecipientSuggestion["type"] }>;
type Lookup = (query: string, signal: AbortSignal) => Promise<RecipientSuggestion[]>;

/** One chip list with a combobox that searches account users and saved contacts. */
function RecipientInput({ field, value, onAdd, onRemove, lookup, known, owner, full, disabled, onSaveContact, autoFocus }: {
  field: RecipientField; value: string[]; onAdd: (items: { email: string; name?: string; type?: RecipientSuggestion["type"] }[]) => string; onRemove: (email: string) => void;
  lookup: Lookup; known: Known; owner: (email: string) => RecipientField | null; full: boolean; disabled: boolean; onSaveContact?: (email: string) => void; autoFocus?: boolean;
}) {
  const id = useId(), listId = `${id}-list`, hintId = `${id}-hint`;
  const [text, setText] = useState(""), [open, setOpen] = useState(false), [active, setActive] = useState(-1), [hint, setHint] = useState("");
  const [result, setResult] = useState<{ query: string; rows: RecipientSuggestion[]; error: boolean }>({ query: "\u0000", rows: [], error: false });
  const query = text.trim();
  useEffect(() => {
    if (!open || disabled) return;
    const controller = new AbortController();
    const timer = setTimeout(() => {
      lookup(query, controller.signal).then((rows) => setResult({ query, rows, error: false })).catch((cause) => { if (cause?.name !== "AbortError") setResult({ query, rows: [], error: true }); });
    }, query ? 200 : 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [open, query, lookup, disabled]);
  const loading = open && result.query !== query;
  const options = useMemo(() => result.query === query ? result.rows.filter((row) => !owner(row.email)) : [], [result, query, owner]);
  const highlighted = active >= 0 && active < options.length ? active : -1;
  function commit(raw: string) {
    const items = parseAddresses(raw);
    if (!items.length) return;
    setHint(onAdd(items)); setText(""); setActive(-1);
  }
  function choose(option: RecipientSuggestion) { setHint(onAdd([{ email: option.email, name: option.name, type: option.type }])); setText(""); setActive(-1); }
  function keyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault(); setOpen(true);
      if (options.length) setActive((current) => event.key === "ArrowDown" ? (current + 1) % options.length : (current <= 0 ? options.length - 1 : current - 1));
    } else if (event.key === "Enter") {
      if (open && highlighted >= 0) { event.preventDefault(); choose(options[highlighted]); }
      else if (query) { event.preventDefault(); commit(text); }
    } else if ((event.key === "," || event.key === ";") && query) { event.preventDefault(); commit(text); }
    else if (event.key === "Backspace" && !text && value.length) onRemove(value[value.length - 1]);
    else if (event.key === "Escape" && open) { event.preventDefault(); event.stopPropagation(); setOpen(false); setActive(-1); }
  }
  function paste(event: ClipboardEvent<HTMLInputElement>) {
    const pasted = event.clipboardData.getData("text");
    if (!/[,;\n\r]/.test(pasted) && !/<[^>]+>/.test(pasted)) return;
    event.preventDefault(); commit(text + pasted);
  }
  const label = FIELD_LABEL[field];
  return <div className={styles.row}>
    <label className={styles.fieldLabel} htmlFor={id}>{label}</label>
    <div className={styles.box} data-disabled={disabled || undefined}>
      <ul className={styles.chips} aria-label={`${label} recipients`}>
        {value.map((email) => {
          const valid = isEmail(email), person = known[emailKey(email)];
          return <li key={email} className={`${styles.chip}${valid ? "" : ` ${styles.invalid}`}`} title={valid ? email : `${email} is not a valid email address`} aria-invalid={!valid || undefined}>
            {!valid && <FiAlertCircle aria-hidden="true" />}
            {person ? <span><strong>{person.name}</strong> <small>{email}</small></span> : <span>{email}</span>}
            {!valid && <span className="sr-only"> (not a valid email address)</span>}
            {valid && !person && onSaveContact && <button type="button" aria-label={`Save ${email} as a contact`} title="Save as contact" disabled={disabled} onClick={() => onSaveContact(email)}><FiUserPlus /></button>}
            <button type="button" aria-label={`Remove ${email} from ${label}`} disabled={disabled} onClick={() => onRemove(email)}><FiX /></button>
          </li>;
        })}
        <li className={styles.inputItem}>
          <input id={id} autoFocus={autoFocus} type="text" inputMode="email" autoComplete="off" spellCheck={false} disabled={disabled || full} value={text}
            placeholder={full ? "Recipient limit reached" : value.length ? "" : "Name or email address"}
            role="combobox" aria-expanded={open} aria-controls={listId} aria-autocomplete="list" aria-describedby={hint ? hintId : undefined}
            aria-activedescendant={open && highlighted >= 0 ? `${listId}-${highlighted}` : undefined}
            onChange={(event) => { setText(event.target.value); setOpen(true); setActive(-1); setHint(""); }}
            onFocus={() => setOpen(true)} onBlur={() => { setOpen(false); setActive(-1); if (query) commit(text); }}
            onKeyDown={keyDown} onPaste={paste} />
        </li>
      </ul>
      {open && <ul id={listId} role="listbox" aria-label={`${label} suggestions`} aria-multiselectable="true" className={styles.listbox}>
        {loading && !options.length ? <li className={styles.status} role="presentation">Searching…</li>
          : result.error ? <li className={styles.status} role="presentation">Suggestions are unavailable. Type an email address.</li>
          : !options.length ? <li className={styles.status} role="presentation">{query ? (isEmail(parseAddresses(query)[0]?.email ?? "") ? "Press Enter to add this address" : "No matching people or contacts") : "No people or contacts to suggest"}</li>
          : options.map((option, index) => <li key={`${option.type}-${option.id}`} id={`${listId}-${index}`} role="option" aria-selected={index === highlighted} className={styles.option}
            onMouseDown={(event) => event.preventDefault()} onMouseEnter={() => setActive(index)} onClick={() => choose(option)}>
            {option.type === "USER" ? <FiUser aria-hidden="true" /> : <FiUsers aria-hidden="true" />}
            <span><strong>{option.name}</strong><small>{option.email}{option.detail ? ` · ${option.detail}` : ""}</small></span>
            <em>{option.type === "USER" ? "User" : "Contact"}</em>
          </li>)}
      </ul>}
    </div>
    {hint && <small id={hintId} className={styles.hint} role="status">{hint}</small>}
  </div>;
}

/**
 * To, Cc and Bcc recipients like a mail client: Cc and Bcc appear on request, addresses are unique across the three
 * lists, and free-form addresses can be saved to the account's contacts.
 */
export default function RecipientsField({ area, value, onChange, organisationIds, max, disabled, canSaveContacts, chooseAccount }: {
  area: string; value: Recipients; onChange: (next: Recipients) => void; organisationIds: string[]; max: number; disabled: boolean; canSaveContacts: boolean; chooseAccount: boolean;
}) {
  const [known, setKnown] = useState<Known>({}), [reveal, setReveal] = useState<Record<"cc" | "bcc", boolean>>({ cc: false, bcc: false }), [saving, setSaving] = useState<string | null>(null);
  const accounts = organisationIds.join(",");
  const lookup = useMemo<Lookup>(() => async (query, signal) => {
    const params = new URLSearchParams({ area, search: query, limit: "10" });
    accounts.split(",").filter(Boolean).forEach((id) => params.append("organisationId", id));
    const response = await fetch(`/api/report-schedules/recipients?${params}`, { signal, cache: "no-store" });
    if (!response.ok) throw Error("Suggestions unavailable");
    return await response.json() as RecipientSuggestion[];
  }, [area, accounts]);
  // Names for recipients saved earlier, so chips show people rather than bare addresses.
  const [initialAddresses] = useState(() => [...value.to, ...value.cc, ...value.bcc].filter((email) => isEmail(email)).map(emailKey));
  useEffect(() => {
    if (!initialAddresses.length) return;
    const controller = new AbortController();
    const params = new URLSearchParams({ area });
    initialAddresses.forEach((email) => params.append("email", email));
    accounts.split(",").filter(Boolean).forEach((id) => params.append("organisationId", id));
    fetch(`/api/report-schedules/recipients?${params}`, { signal: controller.signal, cache: "no-store" })
      .then((response) => response.ok ? response.json() as Promise<RecipientSuggestion[]> : [])
      .then((rows) => setKnown((current) => ({ ...current, ...Object.fromEntries(rows.map((row) => [emailKey(row.email), { name: row.name, type: row.type }])) })))
      .catch(() => {});
    return () => controller.abort();
  }, [area, accounts, initialAddresses]);
  const total = value.to.length + value.cc.length + value.bcc.length;
  const owner = useMemo(() => {
    const index = new Map<string, RecipientField>();
    (["to", "cc", "bcc"] as const).forEach((field) => value[field].forEach((email) => { if (!index.has(emailKey(email))) index.set(emailKey(email), field); }));
    return (email: string) => index.get(emailKey(email)) ?? null;
  }, [value]);
  function add(field: RecipientField, items: { email: string; name?: string; type?: RecipientSuggestion["type"] }[]) {
    const next = { ...value, [field]: [...value[field]] };
    const seen = new Map<string, RecipientField>();
    (["to", "cc", "bcc"] as const).forEach((key) => next[key].forEach((email) => seen.set(emailKey(email), key)));
    const skipped: string[] = []; let count = total, limited = 0;
    const names: Known = {};
    for (const item of items) {
      const key = emailKey(item.email);
      const existing = seen.get(key);
      if (existing) { skipped.push(`${item.email} is already in ${FIELD_LABEL[existing]}`); continue; }
      if (count >= max) { limited++; continue; }
      next[field].push(item.email.trim()); seen.set(key, field); count++;
      if (item.name) names[key] = { name: item.name, type: item.type ?? "CONTACT" };
    }
    if (Object.keys(names).length) setKnown((current) => ({ ...current, ...names }));
    onChange(next);
    const invalid = items.filter((item) => !isEmail(item.email.trim())).length;
    return [skipped.slice(0, 3).join("; "), limited ? `${limited} not added: at most ${max} recipients in total` : "", invalid ? `${invalid} address${invalid === 1 ? " is" : "es are"} not valid` : ""].filter(Boolean).join(". ");
  }
  const remove = (field: RecipientField, email: string) => onChange({ ...value, [field]: value[field].filter((item) => item !== email) });
  const shown = (field: "cc" | "bcc") => reveal[field] || value[field].length > 0;
  const invalidCount = [...value.to, ...value.cc, ...value.bcc].filter((email) => !isEmail(email)).length;
  return <div className={styles.recipients} role="group" aria-labelledby="schedule-recipients-label">
    <div className={styles.heading}>
      <span id="schedule-recipients-label">Recipients</span>
      <span className={styles.links}>
        {!shown("cc") && <button type="button" className={styles.link} disabled={disabled} onClick={() => setReveal((current) => ({ ...current, cc: true }))}>Add Cc</button>}
        {!shown("bcc") && <button type="button" className={styles.link} disabled={disabled} onClick={() => setReveal((current) => ({ ...current, bcc: true }))}>Add Bcc</button>}
      </span>
    </div>
    {(["to", "cc", "bcc"] as const).filter((field) => field === "to" || shown(field)).map((field) => <RecipientInput key={field} field={field} value={value[field]}
      onAdd={(items) => add(field, items)} onRemove={(email) => remove(field, email)} lookup={lookup} known={known} owner={owner}
      full={total >= max} disabled={disabled} onSaveContact={canSaveContacts ? setSaving : undefined} autoFocus={field !== "to" && reveal[field] && !value[field].length} />)}
    <small className={styles.summary}>{total} of {max} recipients. Paste a list separated by commas, semicolons or new lines. Bcc recipients are hidden from everyone else.{invalidCount ? <strong className="st-error"> {invalidCount} invalid address{invalidCount === 1 ? "" : "es"} must be fixed or removed.</strong> : null}</small>
    {saving && createPortal(<ContactDialog area={area} initial={{ email: saving }} chooseAccount={chooseAccount} defaultAccount={organisationIds.length === 1 ? organisationIds[0] : null} onClose={() => setSaving(null)}
      onSaved={(contact) => { setKnown((current) => ({ ...current, [emailKey(contact.email)]: { name: contact.name, type: "CONTACT" } })); setSaving(null); }} />, document.body)}
  </div>;
}
