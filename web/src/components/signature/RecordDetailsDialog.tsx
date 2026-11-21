"use client";
import Link from "next/link";
import { useState, type ReactNode } from "react";
import { FiChevronDown, FiEdit2, FiFileText, FiX } from "react-icons/fi";
import Modal from "./Modal";
import StatusBadge from "./StatusBadge";
import styles from "./RecordDialogs.module.css";

export type DetailAction = {
  label: string;
  onClick?: () => void;
  href?: string;
  danger?: boolean;
  icon?: ReactNode;
};
export type DetailField = { label: string; value: ReactNode; wide?: boolean };

/**
 * Record details: title with status, a two-column field list, and the record's actions in the footer. Up to two
 * actions show as buttons; more fold into an "Actions" menu (danger actions last, in red). Edit sits on the right.
 */
export default function RecordDetailsDialog({ title, subtitle, status, fields, actions = [], onEdit, editLabel = "Edit", onClose, icon }: {
  title: string;
  subtitle?: string;
  status?: unknown;
  fields: DetailField[];
  actions?: DetailAction[];
  onEdit?: () => void;
  editLabel?: string;
  onClose: () => void;
  icon?: ReactNode;
}) {
  const [menuOpen, setMenuOpen] = useState(false);
  const ordered = [...actions.filter((action) => !action.danger), ...actions.filter((action) => action.danger)];
  const inline = ordered.length <= 2 ? ordered : [];
  const folded = ordered.length > 2 ? ordered : [];
  const run = (action: DetailAction) => {
    setMenuOpen(false);
    action.onClick?.();
  };
  const button = (action: DetailAction, menu = false) =>
    action.href ? (
      <Link key={action.label} href={action.href} className={menu ? styles.menuItem : "st-button"} data-danger={action.danger ? "true" : undefined}>
        {action.icon}{action.label}
      </Link>
    ) : (
      <button key={action.label} type="button" className={menu ? styles.menuItem : `st-button${action.danger ? " st-danger" : ""}`}
        data-danger={action.danger ? "true" : undefined} onClick={() => run(action)}>
        {action.icon}{action.label}
      </button>
    );
  return (
    <Modal title={title} size="md" onClose={onClose} className={styles.dialog}>
      <header className={styles.head}>
        <span className={styles.headIcon} aria-hidden="true">{icon ?? <FiFileText />}</span>
        <div className={styles.titles}>
          <h2>{title}</h2>
          {(subtitle || status != null) && (
            <p>
              {status != null && <StatusBadge value={status} />}
              {subtitle && <span>{subtitle}</span>}
            </p>
          )}
        </div>
        <button className="st-icon-button" aria-label="Close details" onClick={onClose}><FiX /></button>
      </header>
      <div className="st-dialog-body">
        <dl className={styles.fields}>
          {fields.map((field) => (
            <div key={field.label} className={field.wide ? styles.wide : undefined}>
              <dt>{field.label}</dt>
              <dd>{field.value === "" || field.value == null ? "—" : field.value}</dd>
            </div>
          ))}
        </dl>
      </div>
      <footer className={styles.foot}>
        <div className={styles.footLeft}>
          {inline.map((action) => button(action))}
          {folded.length > 0 && (
            <div className={styles.menuWrap}>
              <button type="button" className="st-button" aria-haspopup="menu" aria-expanded={menuOpen} onClick={() => setMenuOpen((open) => !open)}>
                Actions <FiChevronDown aria-hidden="true" />
              </button>
              {menuOpen && (
                <div className={styles.menu} role="menu">
                  {folded.map((action, index) => (
                    <div key={action.label} role="none">
                      {action.danger && index > 0 && !folded[index - 1].danger && <hr className={styles.separator} />}
                      {button(action, true)}
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>
        <div className={styles.footRight}>
          <button type="button" className="st-button" onClick={onClose}>Close</button>
          {onEdit && <button type="button" className="st-button st-primary" onClick={onEdit}><FiEdit2 aria-hidden="true" />{editLabel}</button>}
        </div>
      </footer>
    </Modal>
  );
}
