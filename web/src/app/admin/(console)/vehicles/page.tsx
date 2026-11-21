"use client";

import { useMemo, useState } from "react";
import DataTable, { type Column } from "@/components/signature/DataTable";
import FilterMenu from "@/components/signature/FilterMenu";
import AccountPicker from "@/components/signature/AccountPicker";
import type { DataRow } from "@/components/signature/data";

const STATUSES = ["Assigned", "Online", "Offline", "Unassigned"] as const;
const EMPTY_FILTERS = { organisationId: "", status: "" };

const text = (value: unknown, fallback = "—") => (value == null || value === "" ? fallback : String(value));

/**
 * Every vehicle (device with a plate) on the platform, paged, searched and filtered on the server so the
 * register is never silently capped.
 */
export default function GlobalVehiclesPage() {
  const [filters, setFilters] = useState(EMPTY_FILTERS), [draft, setDraft] = useState(EMPTY_FILTERS);
  const endpoint = useMemo(() => {
    const query = new URLSearchParams({ plated: "true" });
    if (filters.organisationId) query.set("organisationId", filters.organisationId);
    if (filters.status) query.set("status", filters.status);
    return `/api/admin/devices?${query}`;
  }, [filters]);
  const columns = useMemo<Column[]>(
    () => [
      { key: "vehiclePlate", label: "Plate number" },
      { key: "organisationName", label: "Organisation", sortable: false, render: (row: DataRow) => text(row.organisationName) },
      { key: "ownerName", label: "Driver", sortable: false, render: (row: DataRow) => text(row.ownerName) },
      { key: "status", label: "Status" },
      { key: "imei", label: "IMEI" },
      { key: "deviceType", label: "Device type", render: (row: DataRow) => text(row.deviceType, "GPS Tracker") },
    ],
    [],
  );
  const detailColumns = useMemo<Column[]>(
    () => [
      ...columns,
      { key: "firmware", label: "Firmware" },
      { key: "createdAt", label: "Added", render: (row: DataRow) => (row.createdAt ? new Date(String(row.createdAt)).toLocaleDateString() : "—") },
    ],
    [columns],
  );
  return (
    <DataTable
      id="admin-vehicles"
      endpoint={endpoint}
      columns={columns}
      detailColumns={detailColumns}
      serverPaged
      scoped={false}
      filterKey={JSON.stringify(filters)}
      filters={
        <FilterMenu
          title="Vehicle filters"
          count={Object.values(filters).filter(Boolean).length}
          onOpen={() => setDraft(filters)}
          onApply={() => setFilters(draft)}
          onClear={() => {
            setFilters(EMPTY_FILTERS);
            setDraft(EMPTY_FILTERS);
          }}
        >
          <div className="st-field">
            <span>Organisation</span>
            <AccountPicker
              endpoint="/api/admin/accounts"
              label="Organisation"
              emptyLabel="All organisations"
              value={draft.organisationId}
              onChange={(organisationId) => setDraft((current) => ({ ...current, organisationId }))}
            />
          </div>
          <label>
            Status
            <select value={draft.status} onChange={(event) => setDraft((current) => ({ ...current, status: event.target.value }))}>
              <option value="">All statuses</option>
              {STATUSES.map((status) => (
                <option key={status} value={status}>
                  {status}
                </option>
              ))}
            </select>
          </label>
        </FilterMenu>
      }
    />
  );
}
