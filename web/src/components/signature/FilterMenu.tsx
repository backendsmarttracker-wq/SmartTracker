"use client";
import { useId, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { FiFilter, FiX } from "react-icons/fi";
import styles from "./FilterMenu.module.css";

export default function FilterMenu({ title = "Filters", count, onOpen, onApply, onClear, children }: {
  title?: string; count: number; onOpen: () => void; onApply: () => void; onClear: () => void; children: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null), panel = useRef<HTMLDivElement>(null), heading = useId(), panelId = useId();
  function close() { panel.current?.hidePopover(); setOpen(false); trigger.current?.focus(); }
  useLayoutEffect(() => {
    if (!open || !panel.current) return;
    const popup = panel.current;
    popup.showPopover();
    function place() {
      const anchor = trigger.current?.getBoundingClientRect();
      if (!anchor) return;
      const width = window.visualViewport?.width ?? innerWidth, height = window.visualViewport?.height ?? innerHeight;
      popup.style.maxHeight = `${height - 32}px`;
      const box = popup.getBoundingClientRect();
      popup.style.left = `${Math.max(16, Math.min(anchor.right - box.width, width - box.width - 16))}px`;
      popup.style.top = `${Math.max(16, Math.min(anchor.bottom + 8, height - box.height - 16))}px`;
    }
    place(); popup.querySelector<HTMLElement>("select:not(:disabled),input:not(:disabled)")?.focus();
    const observer = new ResizeObserver(place); observer.observe(popup);
    window.addEventListener("resize", place); window.addEventListener("scroll", place);
    window.visualViewport?.addEventListener("resize", place);
    return () => { observer.disconnect(); window.removeEventListener("resize", place); window.removeEventListener("scroll", place); window.visualViewport?.removeEventListener("resize", place); if (popup.isConnected && popup.matches(":popover-open")) popup.hidePopover(); };
  }, [open]);
  return <div className={styles.root}>
    <button ref={trigger} type="button" className={`st-button ${count ? styles.applied : ""}`} aria-expanded={open} aria-controls={panelId} aria-haspopup="dialog" onClick={() => { if (open) close(); else { onOpen(); setOpen(true); } }}><FiFilter />Filters{count > 0 && <span className={styles.count}>{count}</span>}</button>
    {count > 0 && <button type="button" className="st-icon-button" aria-label="Clear filters" title="Clear filters" onClick={onClear}><FiX /></button>}
    {open && <div ref={panel} id={panelId} className={styles.panel} popover="auto" role="dialog" aria-labelledby={heading} onToggle={(event) => { if (event.newState === "closed") setOpen(false); }} onKeyDown={(event) => { if (event.key === "Escape") { event.preventDefault(); event.stopPropagation(); close(); } }}>
      <form onSubmit={(event) => { event.preventDefault(); onApply(); close(); }}>
        <header><h2 id={heading}>{title}</h2><button type="button" className="st-icon-button" aria-label="Close filters" onClick={close}><FiX /></button></header>
        <div className={styles.fields}>{children}</div>
        <footer><button type="button" className="st-button" onClick={() => { onClear(); close(); }}>Clear filters</button><div><button type="button" className="st-button" onClick={close}>Cancel</button><button type="submit" className="st-button st-primary">Apply filters</button></div></footer>
      </form>
    </div>}
  </div>;
}
