"use client";
import { useRef, useState, type FormEvent } from "react";
import {
  FiCalendar,
  FiChevronDown,
  FiDownload,
  FiX,
} from "react-icons/fi";
import DevicePicker from "./DevicePicker";
type Props = {
  deviceId: string;
  onDevice: (id: string) => void;
  period: string;
  onPeriod: (period: string) => void;
  from: string;
  to: string;
  onFrom: (value: string) => void;
  onTo: (value: string) => void;
  movement: string;
  onMovement: (value: string) => void;
  loading: boolean;
  hasResults: boolean;
  onSearch: () => void;
  onExport: () => void;
  onClear?: () => void;
  searchLabel?: string;
};
function dateLabel(value: string) {
  const date = new Date(value);
  return Number.isFinite(date.getTime())
    ? new Intl.DateTimeFormat(undefined, {
        day: "2-digit",
        month: "short",
        hour: "2-digit",
        minute: "2-digit",
        hour12: false,
      }).format(date)
    : "Choose date";
}
export default function HistorySearch(props: Props) {
  const [advanced, setAdvanced] = useState(false);
  const dateRange = useRef<HTMLDetailsElement>(null);
  const range = `${dateLabel(props.from)} – ${dateLabel(props.to)}`;
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (
      !props.loading &&
      props.deviceId &&
      props.from &&
      props.to &&
      props.from < props.to
    )
      props.onSearch();
  }
  return (
    <form
      className="st-history-search"
      aria-label="History filters"
      onSubmit={submit}
    >
      <label className="st-field">
        <span>Vehicle</span>
        <DevicePicker label="History vehicle" module="history" kind="vehicles"
          value={props.deviceId} onChange={props.onDevice} required />
      </label>
      <div className="st-field">
        <span>Date range</span>
        <details
          className="st-history-date"
          ref={dateRange}
          onKeyDown={(event) => {
            if (event.key === "Escape") {
              event.stopPropagation();
              event.currentTarget.open = false;
              event.currentTarget
                .querySelector<HTMLElement>("summary")
                ?.focus();
            }
          }}
        >
          <summary className="st-input" title={range}>
            <FiCalendar />
            <span>{range}</span>
            <FiChevronDown />
          </summary>
          <div className="st-history-date-fields">
            <label className="st-field">
              <span>Period</span>
              <select
                className="st-input"
                value={props.period}
                onChange={(event) => props.onPeriod(event.target.value)}
              >
                <option value="today">Today</option>
                <option value="yesterday">Yesterday</option>
                <option value="six-hours">Last 6 hours</option>
                <option value="day">Last 24 hours</option>
                <option value="week">Last 7 days</option>
                <option value="custom">Custom</option>
              </select>
            </label>
            <label className="st-field">
              <span>From</span>
              <input
                className="st-input"
                type="datetime-local"
                aria-label="History from"
                value={props.from}
                max={props.to}
                onChange={(event) => props.onFrom(event.target.value)}
              />
            </label>
            <label className="st-field">
              <span>To</span>
              <input
                className="st-input"
                type="datetime-local"
                aria-label="History to"
                value={props.to}
                min={props.from}
                onChange={(event) => props.onTo(event.target.value)}
              />
            </label>
            {props.from && props.to && props.from >= props.to && (
              <p className="st-error" role="alert">
                The end must be after the start.
              </p>
            )}
            <button
              className="st-button st-small"
              type="button"
              onClick={() => {
                if (dateRange.current) dateRange.current.open = false;
              }}
            >
              Done
            </button>
          </div>
        </details>
      </div>
      <button
        className="st-history-advanced-toggle"
        type="button"
        aria-expanded={advanced}
        onClick={() => setAdvanced((value) => !value)}
      >
        More options
        <FiChevronDown className={advanced ? "is-open" : ""} />
      </button>
      {advanced && (
        <div className="st-history-advanced">
          <label className="st-field">
            <span>Movement</span>
            <select
              className="st-input"
              value={props.movement}
              onChange={(event) => props.onMovement(event.target.value)}
            >
              <option value="all">Drives and stops</option>
              <option value="drives">Drives only</option>
              <option value="stops">Stops only</option>
            </select>
          </label>

        </div>
      )}
      <div className="st-history-search-actions">
        <button
          className="st-button st-primary"
          type="submit"
          disabled={
            props.loading ||
            !props.deviceId ||
            !props.from ||
            !props.to ||
            props.from >= props.to
          }
        >
          {props.loading ? "Loading…" : props.searchLabel ?? "Show history"}
        </button>
        <button
          className="st-button"
          type="button"
          aria-label="Download route"
          title="Download route: PDF trip report, Excel, Google Earth or GPS track"
          disabled={!props.hasResults}
          onClick={props.onExport}
        >
          <FiDownload /> Download
        </button>
      </div>
      {props.hasResults && props.onClear && (
        <button
          className="st-link st-history-clear"
          type="button"
          onClick={props.onClear}
        >
          <FiX aria-hidden="true" /> Clear route
        </button>
      )}
    </form>
  );
}
