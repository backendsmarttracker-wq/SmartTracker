# Device quarantine and explicit approval

Unknown telemetry identities no longer create a row in `devices`. The normal telemetry transaction returns without positions, fuel rows, alerts, Redis fleet state or live broadcasts. Unknown coordinates and raw payloads are dropped, including when the quarantine service is unavailable.

With `TRACKPRO_QUARANTINE_ENABLED=true` (default), a separate pending queue stores only identity, state and observation timestamps. Redis allows at most one observation update per identity per minute and 100 queue operations globally per minute. A locked database gate bounds pending requests to 1,000 across API instances. Redis/database failures, a full queue or a disabled queue cause unknown traffic to be dropped. No tenant, owner, vehicle, position or raw message is automatically assigned.

Root-only review API:

| Method | Route | Behavior |
|---|---|---|
| GET | `/api/v1/admin/device-quarantine?limit=50` | Oldest pending identities, hard cap 100 |
| POST | `/api/v1/admin/device-quarantine/{id}/approve` | Requires exact identity confirmation, organisation, device name and verification note; optional owner must belong to that organisation |
| POST | `/api/v1/admin/device-quarantine/{id}/reject` | Records a reason and prevents the same identity reappearing as pending |

Approval must follow physical or independently verified device ownership. It creates one assigned device and records reviewer/time; a row lock prevents repeated approval. It sends no activation command automatically. Approval/rejection HTTP actions are included in structured admin audit events. A dedicated frontend review screen is not yet implemented; the REST contract is ready for that work. Direct admin device registration remains an explicit trusted path.

IMEI allowlisting is still not cryptographic device authentication. Someone with a known device's IMEI may be able to spoof legacy TCP traffic. MQTT requires separate per-device credentials; native protocol credentials, network restrictions and commissioning evidence depend on hardware capabilities and remain to confirm with physical devices. Do not claim this queue closes that limitation.

V35 adds only quarantine tables and their gate. Local H2 tests exercise isolation, capacity, failure-closed behavior, root permissions, explicit approval and rejection. The complete migration on PostGIS and hardware behavior are still unverified for these local changes. Keep additive tables and disable queue recording if a rollback is required; never restore automatic device registration from untrusted telemetry.
