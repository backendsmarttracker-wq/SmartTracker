"use client";
import Icon from "./Icon";
import type { Accent } from "./accent";
import type { CSSProperties } from "react";

export type SummaryCard = { label: string; value: number | null; accent: Accent; icon: string; hint?: string; filter?: string };
export default function SummaryCards({ cards, loading = false, error = "", active, onFilter, onRetry }: { cards: SummaryCard[]; loading?: boolean; error?: string; active?: string; onFilter?: (filter: string) => void; onRetry?: () => void }) {
  return <div>
    <section className="st-kpi-strip" aria-label="Summary" aria-busy={loading} style={{ "--kpi-count": cards.length } as CSSProperties}>
      {cards.map((card) => <div key={card.label} className="st-kpi-card" data-accent={card.accent} title={card.hint} role={onFilter ? "button" : undefined} tabIndex={onFilter ? 0 : undefined} aria-pressed={onFilter ? active === card.filter : undefined} onClick={onFilter ? () => onFilter(card.filter ?? "") : undefined} onKeyDown={onFilter ? (event) => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); onFilter(card.filter ?? ""); } } : undefined}>
        <span className="st-kpi-card-icon" aria-hidden="true"><Icon name={card.icon} size={20} /></span>
        <span className="st-kpi-card-text"><small>{card.label}</small><strong aria-label={loading ? "Loading count" : card.value === null ? "Count unavailable" : undefined}>{loading ? "…" : card.value === null ? "—" : card.value.toLocaleString()}</strong></span>
      </div>)}
    </section>
    {error && <p className="st-kpi-error" role="alert">{error} {onRetry && <button className="st-button st-small" onClick={onRetry}>Retry counts</button>}</p>}
  </div>;
}
