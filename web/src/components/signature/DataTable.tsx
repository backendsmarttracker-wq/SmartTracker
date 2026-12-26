"use client";
import StatusBadge from "./StatusBadge";
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import {
  FiChevronDown,
  FiChevronLeft,
  FiChevronRight,
  FiChevronsLeft,
  FiChevronsRight,
  FiDownload,
  FiSearch,
  FiSettings,
} from "react-icons/fi";
import { redirectIfUnauthorized } from "@/lib/clientSession";
import { csvDownload, read, rowsFrom, textOf, vehicleName, type DataRow } from "./data";
import { useWorkspace } from "./WorkspaceContext";
import { canManageDevices } from "./access";
import CommandsDialog from "./CommandsDialog";
import RecordDetailsDialog, { type DetailAction, type DetailField } from "./RecordDetailsDialog";
import DeviceEditDialog from "./DeviceEditDialog";
import ImportDialog from "./ImportDialog";
import ConfirmDialog from "./ConfirmDialog";
import { cleanCarrier, cleanSim } from "@/lib/simText";
import { FiTruck, FiUpload } from "react-icons/fi";
import RowActions, { type RowAction } from "./RowActions";
import { scopedJsonRead } from "@/lib/scopedJsonRead";
import { scopedReadKey, tableReads } from "@/lib/scopedReadCache";
export type Column = {
  key: string;
  label: string;
  numeric?: boolean;
  sortable?: boolean;
  render?: (row: DataRow) => ReactNode;
};
const EMPTY_ROWS: DataRow[] = [];
const EMPTY_SELECTION: string[] = [];
/** Plain status-like columns render as coloured badges everywhere this table is used. */
const STATUS_KEY = /^(status|state|connection|connectionStatus|accountStatus|licenceStatus|licenseStatus)$/i;
type TablePrefs = { size: number; search: string; sort: string; descending: boolean; hidden: string[] };
/** Saved display preferences, read synchronously so the first request already uses them. */
function readTablePrefs(storageKey: string, columns: Column[]): TablePrefs {
  const prefs: TablePrefs = { size: 10, search: "", sort: "", descending: false, hidden: [] };
  if (typeof window === "undefined") return prefs;
  try {
    const value = JSON.parse(localStorage.getItem(storageKey) ?? "{}");
    if ([10, 25, 50, 100].includes(value.size)) prefs.size = value.size;
    if (typeof value.search === "string") prefs.search = value.search;
    if (typeof value.sort === "string" && columns.some((column) => column.key === value.sort && column.sortable !== false))
      prefs.sort = value.sort;
    prefs.descending = value.descending === true;
    if (Array.isArray(value.hidden))
      prefs.hidden = value.hidden.filter((key: string) => columns.some((column) => column.key === key));
  } catch {
    /* A damaged preference never prevents loading records. */
  }
  try {
    const requested = new URLSearchParams(window.location.search).get("search");
    if (requested !== null) prefs.search = requested.slice(0, 200);
  } catch {
    /* Ignore an unreadable address. */
  }
  return prefs;
}

export default function DataTable({
  id,
  endpoint,
  columns,
  serverPaged = false,
  scoped = serverPaged,
  rowFilter,
  filters,
  filterKey = "",
  actions,
  deviceRows = false,
  onEdit,
  onDelete,
  detailColumns,
  mapIdKey = "id",
  onQueryChange,
  refreshKey = 0,
  rowActions,
  cacheReads = true,
  searchable = true,
  importEndpoint,
  exportColumns,
  bulkActions,
  onExport,
}: {
  id: string;
  endpoint: string;
  columns: Column[];
  serverPaged?: boolean;
  scoped?: boolean;
  rowFilter?: (row: DataRow) => boolean;
  filters?: ReactNode;
  filterKey?: string;
  actions?: ReactNode;
  deviceRows?: boolean;
  onEdit?: (row: DataRow) => void;
  onDelete?: (row: DataRow) => void;
  detailColumns?: Column[];
  mapIdKey?: string;
  onQueryChange?: (query: { search: string; sort: string }) => void;
  refreshKey?: number;
  rowActions?: (row: DataRow) => RowAction[];
  cacheReads?: boolean;
  /** Shows an Import button that posts CSV rows to this endpoint (vehicle/device import). */
  importEndpoint?: string;
  exportColumns?: Column[];
  bulkActions?: (selected: DataRow[], clear: () => void) => ReactNode;
  onExport?: () => void | Promise<void>;
  /** Hide the search box when the server endpoint cannot search. */
  searchable?: boolean;
}) {
  const { account, scope } = useWorkspace();
  const canManage = canManageDevices(account);
  const cacheContext = scopedReadKey(account, scoped ? scope : null, endpoint);
  const storageKey = `st-table:${account.id}:${id}`;
  const [initialPrefs] = useState(() => readTablePrefs(storageKey, columns));
  const [storedRows, setRows] = useState<DataRow[]>([]),
    [storedTotal, setTotal] = useState(0),
    [storedLoading, setLoading] = useState(true),
    [error, setError] = useState(""),
    [search, setSearch] = useState(initialPrefs.search),
    [sort, setSort] = useState(initialPrefs.sort),
    [descending, setDescending] = useState(initialPrefs.descending),
    [size, setSize] = useState(initialPrefs.size),
    [page, setPage] = useState(1),
    [storedPicked, setPicked] = useState<string[]>([]),
    [storedDetail, setDetail] = useState<DataRow | null>(null),
    [commandsFor, setCommandsFor] = useState<DataRow | null>(null),
    [editingDevice, setEditingDevice] = useState<DataRow | null>(null),
    [archiving, setArchiving] = useState<DataRow | null>(null),
    [archiveBusy, setArchiveBusy] = useState(false),
    [exporting, setExporting] = useState(false),
    [archiveError, setArchiveError] = useState(""),
    [importOpen, setImportOpen] = useState(false),
    [hidden, setHidden] = useState<string[]>(initialPrefs.hidden),
    [revision, setRevision] = useState(0),
    [prefsKey, setPrefsKey] = useState(storageKey);
  if (prefsKey !== storageKey) {
    // Another signed-in actor or table id: adopt that table's saved preferences (render-phase reset).
    const next = readTablePrefs(storageKey, columns);
    setPrefsKey(storageKey);
    setSize(next.size);
    setSearch(next.search);
    setSort(next.sort);
    setDescending(next.descending);
    setHidden(next.hidden);
  }
  const [resolvedContext, setResolvedContext] = useState("");
  const rows = resolvedContext === cacheContext ? storedRows : EMPTY_ROWS;
  const total = resolvedContext === cacheContext ? storedTotal : 0;
  const loading = storedLoading || resolvedContext !== cacheContext;
  const picked = resolvedContext === cacheContext ? storedPicked : EMPTY_SELECTION;
  const detail = resolvedContext === cacheContext ? storedDetail : null;
  const top = useRef<HTMLDivElement>(null),
    body = useRef<HTMLDivElement>(null);
  const previousScope = useRef(JSON.stringify(scope));
  const previousEndpoint = useRef(endpoint);
  const appliedKey = useRef("");
  useEffect(() => {
    const timer = setTimeout(() => { setPage(1); setPicked([]); }, 0);
    return () => clearTimeout(timer);
  }, [filterKey]);
  useEffect(() => {
    onQueryChange?.({
      search,
      sort: sort ? `${sort},${descending ? "desc" : "asc"}` : "",
    });
  }, [search, sort, descending, onQueryChange]);
  useEffect(() => {
    if (prefsKey !== storageKey) return;
    try {
      localStorage.setItem(
        storageKey,
        JSON.stringify({ size, search, sort, descending, hidden }),
      );
    } catch {
      /* Display preferences remain usable in memory. */
    }
  }, [storageKey, prefsKey, size, search, sort, descending, hidden]);
  useEffect(() => {
    const controller = new AbortController();
    const target = (pageNumber: number) => {
      const url = new URL(endpoint, window.location.origin);
      if (serverPaged) {
        url.searchParams.set("page", String(pageNumber - 1));
        url.searchParams.set("size", String(size));
        url.searchParams.set("search", search);
        if (sort) url.searchParams.set("sort", sort + "," + (descending ? "desc" : "asc"));
        if (scoped) scope?.forEach((value) => url.searchParams.append("organisationId", value));
      }
      // revision/refreshKey are part of the key, so a refresh never reuses an older answer.
      return { path: url.pathname + url.search, key: `${cacheContext}:${url.search}:${revision}:${refreshKey}` };
    };
    const load = (request: { path: string; key: string }, signal?: AbortSignal): Promise<DataRow> =>
      cacheReads
        ? scopedJsonRead<DataRow>(request.path, request.key, signal, tableReads)
        : fetch(request.path, { cache: "no-store", signal }).then(async (response) => {
            if (await redirectIfUnauthorized(response)) throw Error("Your session expired.");
            const data = await response.json().catch(() => null);
            if (!response.ok) throw Error(data?.message ?? "Records could not be loaded.");
            return data;
          });
    const current = target(page);
    const cached = cacheReads ? tableReads.peek<DataRow>(current.key) : undefined;
    function apply(data: DataRow) {
      setResolvedContext(cacheContext);
      setRows(rowsFrom(data));
      setTotal(typeof data?.totalElements === "number" ? data.totalElements : rowsFrom(data).length);
      // A background revalidation of the same page keeps the operator's selection.
      if (appliedKey.current !== current.key) setPicked([]);
      appliedKey.current = current.key;
    }
    /** Warm the next page so Next is instant; it is shared with the request the click will make. */
    function prefetch(data: DataRow) {
      if (!cacheReads || !serverPaged) return;
      const totalCount = typeof data?.totalElements === "number" ? data.totalElements : 0;
      if (page * size >= totalCount) return;
      const next = target(page + 1);
      if (tableReads.peek(next.key)?.fresh) return;
      void load(next).catch(() => undefined);
    }
    const timer = setTimeout(
      () => {
        if (previousEndpoint.current !== endpoint) {
          previousEndpoint.current = endpoint;
          setPicked([]); setDetail(null);
          if (page !== 1) { setPage(1); return; }
        }
        const scopeKey = JSON.stringify(scope);
        if (scoped && previousScope.current !== scopeKey) {
          previousScope.current = scopeKey;
          setPicked([]);
          if (page !== 1) {
            setPage(1);
            return;
          }
        }
        if (scoped && scope?.length === 0) {
          setResolvedContext(cacheContext);
          setRows([]);
          setTotal(0);
          setLoading(false);
          return;
        }
        setError("");
        if (cached) {
          // Paint the last known page at once; only ask the server again once it is older than the TTL.
          apply(cached.value);
          if (cached.fresh) {
            setLoading(false);
            prefetch(cached.value);
            return;
          }
        }
        // Previous rows stay on screen (dimmed) until the new page arrives.
        setLoading(true);
        load(current, controller.signal)
          .then((data) => {
            if (controller.signal.aborted) return;
            apply(data);
            prefetch(data);
          })
          .catch((cause) => {
            if (!controller.signal.aborted && cause.name !== "AbortError") {
              setResolvedContext(cacheContext);
              setError(cause.message);
              setRows([]);
              setTotal(0);
            }
          })
          .finally(() => {
            if (!controller.signal.aborted) setLoading(false);
          });
      },
      cached || !serverPaged ? 0 : 180,
    );
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [
    endpoint,
    serverPaged,
    page,
    size,
    search,
    sort,
    descending,
    revision,
    refreshKey,
    scope,
    scoped,
    cacheReads,
    cacheContext,
  ]);
  const visibleColumns = useMemo(
    () => columns.filter((column) => !hidden.includes(column.key)),
    [columns, hidden],
  );
  const filtered = useMemo(() => {
    let values = rows;
    if (rowFilter) values = values.filter(rowFilter);
    if (scoped && scope !== null && !serverPaged)
      values = values.filter((row) =>
        scope.includes(String(row.organisationId ?? "")),
      );
    if (!serverPaged && search)
      values = values.filter((row) =>
        columns
          .map((column) => textOf(read(row, column.key), ""))
          .join(" ")
          .toLowerCase()
          .includes(search.toLowerCase()),
      );
    if (!serverPaged && sort)
      values = [...values].sort((a, b) => {
        const x = read(a, sort),
          y = read(b, sort);
        const result =
          typeof x === "number" && typeof y === "number"
            ? x - y
            : textOf(x, "").localeCompare(textOf(y, ""), undefined, {
                numeric: true,
              });
        return descending ? -result : result;
      });
    return values;
  }, [
    rows,
    rowFilter,
    scope,
    scoped,
    serverPaged,
    search,
    columns,
    sort,
    descending,
  ]);
  const count = serverPaged ? total : filtered.length,
    pages = Math.max(1, Math.ceil(count / size)),
    safePage = Math.min(page, pages),
    slice = serverPaged
      ? filtered
      : filtered.slice((safePage - 1) * size, safePage * size);
  const rowKey = (row: DataRow, index: number) =>
    String(row.id ?? row.deviceId ?? index);
  const all =
    slice.length > 0 &&
    slice.every((row, index) => picked.includes(rowKey(row, index)));
  useEffect(() => {
    const upper = top.current,
      lower = body.current;
    if (!upper || !lower) return;
    const resize = () => {
      const inner = upper.firstElementChild as HTMLElement;
      if (inner) inner.style.width = `calc(100% + ${Math.max(0, lower.scrollWidth - lower.clientWidth)}px)`;
      upper.scrollLeft = lower.scrollLeft;
      upper.hidden = lower.scrollWidth <= lower.clientWidth + 2;
    };
    resize();
    const observer = new ResizeObserver(resize);
    observer.observe(lower);
    if (lower.firstElementChild) observer.observe(lower.firstElementChild);
    return () => observer.disconnect();
  }, [visibleColumns, loading, rows]);
  /** Server-paged tables export every matching row (up to 5,000), not just the page on screen. */
  async function allRows(): Promise<DataRow[]> {
    const out: DataRow[] = [];
    for (let pageIndex = 0; pageIndex < 50; pageIndex++) {
      const url = new URL(endpoint, window.location.origin);
      url.searchParams.set("page", String(pageIndex));
      url.searchParams.set("size", "100");
      url.searchParams.set("search", search);
      if (sort) url.searchParams.set("sort", sort + "," + (descending ? "desc" : "asc"));
      if (scoped) scope?.forEach((value) => url.searchParams.append("organisationId", value));
      const response = await fetch(url.pathname + url.search, { cache: "no-store" });
      if (await redirectIfUnauthorized(response)) throw Error("Your session expired.");
      const data = await response.json().catch(() => null);
      if (!response.ok) throw Error(data?.message ?? "Records could not be exported.");
      const batch = rowsFrom(data).filter((row) => !rowFilter || rowFilter(row));
      out.push(...batch);
      const totalPages = typeof data?.totalPages === "number" ? data.totalPages : 1;
      if (pageIndex + 1 >= totalPages || !rowsFrom(data).length) break;
    }
    return out;
  }
  async function download(selected = false) {
    let values = selected
      ? filtered.filter((row, index) => picked.includes(rowKey(row, index)))
      : filtered;
    if (!selected && serverPaged) {
      try { values = await allRows(); }
      catch (cause) { setError(cause instanceof Error ? cause.message : "Records could not be exported."); return; }
    }
    csvDownload(
      id + ".csv",
      (exportColumns ?? visibleColumns).map((column) => column.label),
      values.map((row) =>
        (exportColumns ?? visibleColumns).map((column) => read(row, column.key)),
      ),
    );
  }
  // Ledger rows (expenses, documents, tyres…) only reference a vehicle; only real device rows get the vehicle layout.
  const deviceDetail = deviceRows && mapIdKey === "id";
  function deviceFields(row: DataRow): DetailField[] {
    const date = (value: unknown) => (value ? new Date(String(value)).toLocaleString() : "");
    return [
      { label: "Vehicle", value: textOf(read(row, "vehiclePlate"), "") },
      { label: "Name", value: textOf(read(row, "name"), "") },
      { label: "IMEI", value: textOf(read(row, "imei"), "") },
      { label: "Device type", value: textOf(read(row, "deviceType"), "") },
      { label: "SIM card", value: cleanSim(String(read(row, "simNumber", "simCard") ?? "")) },
      { label: "Carrier", value: cleanCarrier(String(read(row, "mobileCarrier") ?? "")) },
      { label: "Account", value: textOf(read(row, "organisationName"), "") },
      { label: "Owner", value: textOf(read(row, "ownerName"), "") },
      { label: "Linked gateway", value: textOf(read(row, "gatewayDeviceName"), "") },
      { label: "Firmware", value: textOf(read(row, "firmware"), "") },
      { label: "Registered", value: date(read(row, "createdAt")) },
      { label: "Map icon", value: textOf(read(row, "objectIcon"), "") },
    ];
  }

  function detailActions(row: DataRow): DetailAction[] {
    const deviceId = row[mapIdKey] ? String(row[mapIdKey]) : "";
    const list: DetailAction[] = [];
    if (deviceRows && deviceId) {
      list.push({ label: "View on live map", href: `/app/map?vehicle=${encodeURIComponent(deviceId)}` });
      if (canManage) list.push({ label: "Send command", onClick: () => { setCommandsFor(row); setDetail(null); } });
      list.push({ label: "Open vehicle page", href: `/app/devices/${encodeURIComponent(deviceId)}` });
      if (canManage && !onDelete) list.push({ label: "Archive vehicle", danger: true, onClick: () => { setArchiveError(""); setArchiving(row); setDetail(null); } });
    }
    if (onDelete) list.push({ label: "Delete", danger: true, onClick: () => { onDelete(row); setDetail(null); } });
    return list;
  }

  /** Large exports can take a while; the button shows progress and cannot be pressed twice. */
  async function runExport() {
    if (exporting) return;
    setExporting(true);
    try { await (onExport ? onExport() : download()); } finally { setExporting(false); }
  }

  async function archiveDevice() {
    if (!archiving || archiveBusy) return;
    setArchiveBusy(true);
    setArchiveError("");
    try {
      const response = await fetch(`/api/devices/${encodeURIComponent(String(archiving[mapIdKey]))}`, { method: "DELETE" });
      if (!response.ok) {
        const body = await response.json().catch(() => null) as { message?: string } | null;
        setArchiveError(body?.message ?? "The vehicle could not be archived.");
        return;
      }
      setArchiving(null);
      setRevision((value) => value + 1);
    } catch {
      setArchiveError("The vehicle could not be archived. Check your connection.");
    } finally {
      setArchiveBusy(false);
    }
  }

  return (
    <>
      <section className="st-card st-register-card">
        <div className="st-table-tools">
          {searchable && <label className="st-search">
            <FiSearch />
            <input
              aria-label="Search table"
              placeholder="Search records"
              value={search}
              onChange={(event) => {
                setSearch(event.target.value);
                setPage(1);
                setPicked([]);
              }}
            />
          </label>}
          <div className="st-toolbar-right">
            {filters}
            {/* Phones show rows as cards without a header row, so sorting moves here. */}
            <select
              className="st-input st-card-sort"
              aria-label="Sort records"
              value={sort ? `${sort},${descending ? "desc" : "asc"}` : ""}
              onChange={(event) => {
                const [key, direction] = event.target.value.split(",");
                setSort(key);
                setDescending(direction === "desc");
                setPage(1);
              }}
            >
              <option value="">Sort by</option>
              {visibleColumns.filter((column) => column.sortable !== false).flatMap((column) => [
                <option key={`${column.key}-asc`} value={`${column.key},asc`}>{column.label} ↑</option>,
                <option key={`${column.key}-desc`} value={`${column.key},desc`}>{column.label} ↓</option>,
              ])}
            </select>
            <details className="st-column-picker">
              <summary className="st-button">
                <FiSettings />
                Columns
                <FiChevronDown />
              </summary>
              <div className="st-popover">
                {columns.map((column) => (
                  <label key={column.key}>
                    <input
                      type="checkbox"
                      checked={!hidden.includes(column.key)}
                      disabled={
                        !hidden.includes(column.key) &&
                        visibleColumns.length === 1
                      }
                      onChange={(event) =>
                        setHidden(
                          event.target.checked
                            ? hidden.filter((key) => key !== column.key)
                            : [...hidden, column.key],
                        )
                      }
                    />
                    {column.label}
                  </label>
                ))}
              </div>
            </details>
            <button
              className="st-button st-tool-icon"
              disabled={loading || exporting || !filtered.length}
              aria-busy={exporting}
              onClick={() => void runExport()}
            >
              <FiDownload />
              {exporting ? "Preparing export…" : "Export CSV"}
            </button>
            {importEndpoint && canManage && (
              <button className="st-button st-tool-icon" onClick={() => setImportOpen(true)}>
                <FiUpload />
                Import
              </button>
            )}
            {actions}
          </div>
        </div>
        {picked.length > 0 && (
          <div className="st-table-tools st-bulk" role="region" aria-label="Selected rows">
            <strong>{picked.length} selected</strong>
            {bulkActions?.(filtered.filter((row, index) => picked.includes(rowKey(row, index))), () => setPicked([]))}
            <button className="st-button st-small" onClick={() => void download(true)}>
              <FiDownload />
              Export selected
            </button>
            <button className="st-button st-small" onClick={() => setPicked([])}>
              Clear
            </button>
          </div>
        )}
        {error && (
          <div className="st-error" role="alert">
            {error}{" "}
            <button onClick={() => setRevision((value) => value + 1)}>
              Retry
            </button>
          </div>
        )}
        <div
          className="st-dual-scroll"
          aria-hidden="true"
          ref={top}
          onScroll={(event) => {
            if (body.current)
              body.current.scrollLeft = event.currentTarget.scrollLeft;
          }}
        >
          <div style={{ height: 1 }} />
        </div>
        <div
          className="st-table-scroll"
          role="region"
          aria-label="Records table"
          aria-busy={loading}
          tabIndex={0}
          ref={body}
          onScroll={(event) => {
            if (top.current)
              top.current.scrollLeft = event.currentTarget.scrollLeft;
          }}
        >
          <table className="st-table st-register" role="table">
            <thead>
              <tr>
                <th>
                  <input
                    type="checkbox"
                    aria-label="Select visible rows"
                    checked={all}
                    ref={(input) => { if (input) input.indeterminate = !all && slice.some((row, index) => picked.includes(rowKey(row, index))); }}
                    onChange={(event) =>
                      setPicked(event.target.checked ? slice.map(rowKey) : [])
                    }
                  />
                </th>
                {visibleColumns.map((column, columnIndex) => (
                  <th
                    key={column.key}
                    className={`${column.numeric ? "st-number" : ""}${columnIndex === 0 ? " st-identity" : ""}`}
                    aria-sort={column.sortable === false ? undefined : sort === column.key ? descending ? "descending" : "ascending" : "none"}
                  >
                    {column.sortable === false ? column.label : <button
                      type="button"
                      onClick={() => {
                        if (sort === column.key)
                          setDescending((value) => !value);
                        else {
                          setSort(column.key);
                          setDescending(false);
                        }
                        setPage(1);
                      }}
                    >
                      {column.label}
                      {sort === column.key ? (descending ? " ↓" : " ↑") : ""}
                    </button>}
                  </th>
                ))}
                <th className="st-row-actions-heading">Actions</th>
              </tr>
            </thead>
            <tbody>
              {loading && !slice.length ? (
                <tr>
                  <td colSpan={visibleColumns.length + 2}>
                    <div className="st-empty" role="status">
                      Loading records…
                    </div>
                  </td>
                </tr>
              ) : !slice.length ? (
                <tr>
                  <td colSpan={visibleColumns.length + 2}>
                    <div className="st-empty">
                      {error
                        ? "No records loaded."
                        : search
                          ? "No records match your search."
                          : "No records in this scope."}
                    </div>
                  </td>
                </tr>
              ) : (
                slice.map((row, index) => {
                  const key = rowKey(row, index);
                  return (
                    <tr
                      key={key}
                      data-selected={picked.includes(key)}
                      tabIndex={0}
                      aria-label={`Open ${textOf(read(row, columns[0].key))}`}
                      onClick={(event) => {
                        if (
                          !(event.target as HTMLElement).closest(
                            "input,button,a,[role=menu]",
                          )
                        )
                          setDetail(row);
                      }}
                      onKeyDown={(event) => {
                        if (
                          event.key === "Enter" &&
                          event.target === event.currentTarget
                        ) {
                          event.preventDefault();
                          setDetail(row);
                        }
                      }}
                    >
                      <td role="cell">
                        <input
                          type="checkbox"
                          aria-label={`Select ${textOf(read(row, columns[0].key))}`}
                          checked={picked.includes(key)}
                          onChange={(event) =>
                            setPicked(
                              event.target.checked
                                ? [...picked, key]
                                : picked.filter((id) => id !== key),
                            )
                          }
                        />
                      </td>
                      {visibleColumns.map((column, columnIndex) => (
                        <td
                          key={column.key}
                          role="cell"
                          data-label={column.label}
                          data-badge={STATUS_KEY.test(column.key) || undefined}
                          className={`${column.numeric ? "st-number" : ""}${columnIndex === 0 ? " st-identity" : ""}`}
                        >
                          {column.render
                            ? column.render(row)
                            : STATUS_KEY.test(column.key)
                              ? <StatusBadge value={read(row, column.key)} />
                              : textOf(read(row, column.key))}
                        </td>
                      ))}
                      <td className="st-row-actions-cell" role="cell"><RowActions label={[read(row,columns[0].key),row.name,row.vehiclePlate,row.imei,row.id].map((value)=>value==null?"":String(value).trim()).find((value)=>value&&value!=="—")??"row"} items={[
                        { label: "View details", onClick: () => setDetail(row) },
                        ...(onEdit ? [{ label: "Edit", onClick: () => onEdit(row) }] : deviceRows && canManage && Boolean(row[mapIdKey]) ? [{ label: "Edit vehicle", onClick: () => setEditingDevice(row) }] : []),
                        ...(deviceRows && Boolean(row[mapIdKey]) ? [{ label: "View on live map", href: `/app/map?vehicle=${encodeURIComponent(String(row[mapIdKey]))}` },{ label: "Device details", href: `/app/devices/${encodeURIComponent(String(row[mapIdKey]))}` }, ...(canManageDevices(account) ? [{ label: "Send command", onClick: () => setCommandsFor(row) }] : [])] : []),
                        ...(rowActions?.(row) ?? []),
                        ...(onDelete ? [{ label: "Delete record", destructive: true, onClick: () => onDelete(row) }] : []),
                      ]} /></td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
        <footer className="st-table-footer">
          <span>
            Showing {count ? (safePage - 1) * size + 1 : 0}–
            {Math.min(safePage * size, count)} of {count}
          </span>
          <div className="st-pagination">
            <label>
              Rows{" "}
              <select
                aria-label="Rows per page"
                value={size}
                onChange={(event) => {
                  setSize(Number(event.target.value));
                  setPage(1);
                }}
              >
                {[10, 25, 50, 100].map((value) => (
                  <option key={value}>{value}</option>
                ))}
              </select>
            </label>
            <button
              aria-label="First page"
              disabled={safePage <= 1}
              onClick={() => setPage(1)}
            >
              <FiChevronsLeft />
            </button>
            <button
              aria-label="Previous page"
              disabled={safePage <= 1}
              onClick={() => setPage((value) => value - 1)}
            >
              <FiChevronLeft />
            </button>
            <span>
              {safePage} / {pages}
            </span>
            <button
              aria-label="Next page"
              disabled={safePage >= pages}
              onClick={() => setPage((value) => value + 1)}
            >
              <FiChevronRight />
            </button>
            <button
              aria-label="Last page"
              disabled={safePage >= pages}
              onClick={() => setPage(pages)}
            >
              <FiChevronsRight />
            </button>
          </div>
        </footer>
      </section>
      {detail && (
        <RecordDetailsDialog
          icon={deviceDetail ? <FiTruck /> : undefined}
          title={deviceDetail ? vehicleName(detail) : textOf(read(detail, columns[0].key))}
          subtitle={deviceDetail ? [textOf(read(detail, "imei"), ""), textOf(read(detail, "deviceType"), "")].filter(Boolean).join(" · ") : undefined}
          status={read(detail, "status") ?? undefined}
          fields={deviceDetail ? deviceFields(detail) : (detailColumns ?? columns).map((column) => ({
            label: column.label,
            value: column.render ? column.render(detail) : textOf(read(detail, column.key)),
          }))}
          actions={[...detailActions(detail), ...(rowActions?.(detail) ?? []).map((action) => ({ ...action, danger: action.destructive, onClick: action.onClick ? () => { setDetail(null); action.onClick?.(); } : undefined }))]}
          onEdit={onEdit ? () => { onEdit(detail); setDetail(null); }
            : deviceRows && canManage && Boolean(detail[mapIdKey]) ? () => { setEditingDevice(detail); setDetail(null); } : undefined}
          editLabel={deviceDetail ? "Edit vehicle" : "Edit"}
          onClose={() => setDetail(null)}
        />
      )}
      {commandsFor && Boolean(commandsFor[mapIdKey]) && (
        <CommandsDialog
          deviceId={String(commandsFor[mapIdKey])}
          deviceName={textOf(read(commandsFor, "vehiclePlate", "name", "imei"))}
          canControlEngine={canManageDevices(account)}
          onClose={() => setCommandsFor(null)}
        />
      )}
      {editingDevice && (
        <DeviceEditDialog
          row={editingDevice}
          onClose={() => setEditingDevice(null)}
          onSaved={() => { setEditingDevice(null); setRevision((value) => value + 1); }}
        />
      )}
      <ConfirmDialog
        open={archiving !== null}
        title="Archive vehicle"
        message={archiving ? `Archive ${vehicleName(archiving)}? It leaves the live fleet and its licence seat returns to the account with any unused days. Its trips, alerts and reports are kept, and its tracker can be registered on another vehicle. If only the tracker is faulty, use Replace tracker instead.` : ""}
        confirmLabel="Archive vehicle"
        busyLabel="Archiving…"
        busy={archiveBusy}
        error={archiveError}
        onConfirm={() => void archiveDevice()}
        onClose={() => { if (!archiveBusy) setArchiving(null); }}
      />
      {importOpen && importEndpoint && (
        <ImportDialog
          endpoint={importEndpoint}
          onClose={() => setImportOpen(false)}
          onImported={() => setRevision((value) => value + 1)}
        />
      )}
    </>
  );
}
