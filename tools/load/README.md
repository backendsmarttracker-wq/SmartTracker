# Load and latency tooling

Three dependency-free tools measure capacity against a running Smart Tracker stack. Results are only production evidence when run against the production-sized server with production configuration; local runs validate the tools, not capacity.

| Tool | Measures | Budget |
|---|---|---|
| `device-simulator.mjs` | Persistent GT06 (5023) and Teltonika Codec 8 (5027) connections, timestamped positions, Teltonika commit-to-acknowledgement latency, disconnects | No disconnects; acknowledgement p95 < 500 ms at target fleet size |
| `k6-api.js` (k6) | Session, live-map object page, dashboard snapshot and directory latency under concurrent viewers | API p95 < 300 ms; live-map page p95 < 1 s; session p95 < 100 ms; errors < 1 % |
| `ws-latency.mjs` | Ingest-to-screen latency over STOMP for real signed-in sessions | p95 < 2 s |

Simulated trackers must be registered first (bulk device API) with IMEIs `--imei-base` … `--imei-base + devices - 1`, and must hold a tracking licence to appear on the live map and realtime feeds. Credentials for k6 and the WebSocket probe come from `EMAIL`/`PASSWORD` environment variables and are never written to output.

Run the simulator and probe on the same host so clock skew does not distort ingest-to-screen latency. Record the server size, configuration, fleet size, reporting interval, records per packet and viewer count with every result.

```bash
node tools/load/device-simulator.mjs --host <server> --devices 500 --interval 10 --duration 600 --mix 0.5 --records 1 --out sim.json
EMAIL=... PASSWORD=... node tools/load/ws-latency.mjs --api https://api.<domain> --origin https://app.<domain> --sessions 20 --devices 100 --duration 600 --out ws.json
k6 run -e API=https://api.<domain> -e EMAIL=... -e PASSWORD=... -e VUS=50 -e DURATION=10m tools/load/k6-api.js --summary-export api.json
```
