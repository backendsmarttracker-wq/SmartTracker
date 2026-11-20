export default function CustomFieldsPage() {
  return (
    <div className="p-6 grid gap-6">
      <div className="rounded-3xl border border-divider bg-surface p-8">
        <div className="text-xs font-bold tracking-widest uppercase" style={{ color: 'var(--st-blue, #1d4ed8)' }}>Configurations</div>
        <h1 className="mt-2 text-2xl font-extrabold tracking-tight" style={{ color: 'var(--st-ink, #0f172a)' }}>Custom Fields</h1>
        <p className="mt-4 text-sm leading-6 text-muted">Define custom data fields for vehicles, drivers, trips, and other fleet entities.</p>
      </div>
      <div className="rounded-3xl border border-divider bg-surface p-6">
        <div className="text-sm font-extrabold" style={{ color: 'var(--st-ink, #0f172a)' }}>Defined fields</div>
        <div className="mt-4 grid gap-3">
          {[
            { name: 'Cargo Type', entity: 'Vehicle', type: 'Dropdown', required: true },
            { name: 'Driver Licence No.', entity: 'Driver', type: 'Text', required: true },
            { name: 'Trip Purpose', entity: 'Trip', type: 'Text', required: false },
            { name: 'Fuel Card No.', entity: 'Vehicle', type: 'Text', required: false },
          ].map((f) => (
            <div key={f.name} className="flex items-center justify-between rounded-2xl border p-4" style={{ borderColor: 'var(--st-line, #e3e8f0)', background: 'var(--st-surface, #fff)' }}>
              <div>
                <div className="text-sm font-extrabold" style={{ color: 'var(--st-ink, #0f172a)' }}>{f.name}</div>
                <div className="mt-0.5 text-xs" style={{ color: 'var(--st-blue, #1d4ed8)' }}>{f.entity} · {f.type}</div>
              </div>
              <div className="text-xs font-semibold px-3 py-1 rounded-full" style={{ background: f.required ? 'color-mix(in srgb, var(--st-red, #c22a31) 12%, transparent)' : 'var(--st-blue-soft, #e8effd)', color: f.required ? 'var(--st-red, #c22a31)' : 'var(--st-ink, #0f172a)' }}>
                {f.required ? 'Required' : 'Optional'}
              </div>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
