/** Sortable properties the backend accepts for each record kind. Unknown sorts fall back to the default order. */
export const LEDGER_SORTS: Record<string, string[]> = {
  vendors: ["name", "contactName", "contactPhone", "contactEmail", "createdAt"],
  expenses: ["vehiclePlate", "expenseDate", "amount", "description", "createdAt"],
  documents: ["title", "vehiclePlate", "expiryDate", "createdAt"],
  consigners: ["name", "contactPhone", "contactEmail", "address", "createdAt"],
  elock: ["lockSerial", "lastEventAt", "notes", "createdAt"],
  tyres: ["vehiclePlate", "position", "brand", "serialNo", "pressurePsi", "nextCheckDate", "createdAt"],
  drivers: ["displayName", "email", "scoreTotal", "scoreBand", "totalTripsScored", "lastScoredAt", "createdAt", "enabled"],
  devices: ["name", "imei", "vehiclePlate", "deviceType", "organisationName", "status", "createdAt"],
};

/** Builds one bounded server-page query (page, size ≤ 200, allow-listed sort). Returns null when invalid. */
export function ledgerPageQuery(input: URLSearchParams, kind: string, defaultSort: string | null, defaultSize = 25) {
  const page = Number(input.get("page") ?? 0), size = Number(input.get("size") ?? defaultSize);
  if (!Number.isSafeInteger(page) || page < 0 || page > 100000 || !Number.isSafeInteger(size) || size < 1 || size > 200) return null;
  const query = new URLSearchParams({ page: String(page), size: String(size) });
  const [property, direction = "asc"] = input.get("sort")?.split(",") ?? [];
  if (property && (LEDGER_SORTS[kind] ?? []).includes(property) && ["asc", "desc"].includes(direction)) query.set("sort", `${property},${direction}`);
  else if (defaultSort) query.set("sort", defaultSort);
  return query;
}
