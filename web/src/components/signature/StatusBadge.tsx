/** Coloured status pill for tables. Tones come from theme tokens, so they read in light and dark themes. */
const TONES: [RegExp, string][] = [
  [/^(online|active|moving|enabled|connected|licensed|resolved|delivered|ok|healthy)$/i, "good"],
  [/^(idle|assigned|pending|queued|trial|expiring|warning|no gps)/i, "warn"],
  [/^(stopped|offline|disconnected|expired|failed|suspended|churned|error|critical|blocked)$/i, "bad"],
];

export function statusTone(value: unknown) {
  const text = String(value ?? "").trim();
  return TONES.find(([pattern]) => pattern.test(text))?.[1] ?? "neutral";
}

export default function StatusBadge({ value }: { value: unknown }) {
  const text = String(value ?? "").trim();
  if (!text) return <span className="st-status-badge" data-tone="neutral">—</span>;
  return (
    <span className="st-status-badge" data-tone={statusTone(text)}>
      <i aria-hidden="true" />
      {text}
    </span>
  );
}
