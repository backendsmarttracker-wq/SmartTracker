"use client";

import { useMemo } from "react";
import DataTable, { type Column } from "@/components/signature/DataTable";
import type { DataRow } from "@/components/signature/data";

function detailsText(value: unknown) {
  if (value == null || value === "") return "—";
  if (typeof value === "string") return value;
  try {
    return JSON.stringify(value);
  } catch {
    return String(value);
  }
}

/** Platform audit log, paged and searched on the server (newest first). */
export default function AuditLogPage() {
  const columns = useMemo<Column[]>(
    () => [
      {
        key: "createdAt",
        label: "Timestamp",
        sortable: false,
        render: (row: DataRow) => (row.createdAt ? new Date(String(row.createdAt)).toLocaleString() : "—"),
      },
      { key: "action", label: "Action", sortable: false },
      { key: "details", label: "Details", sortable: false, render: (row: DataRow) => detailsText(row.details) },
    ],
    [],
  );
  return (
    <DataTable
      id="admin-audit-log"
      endpoint="/api/admin/audit-log"
      columns={columns}
      serverPaged
      scoped={false}
    />
  );
}
