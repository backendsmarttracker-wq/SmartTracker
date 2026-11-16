# Fleet AI

## Architecture

The previous implementation assembled a fleet snapshot in `FleetAiAssistantService` and sent it directly to a CPU vLLM/Qwen endpoint. Authentication and tenant filtering worked, but unquantized CPU generation was too slow and every question received the same broad snapshot.

The new flow is:

1. The authenticated Spring backend derives the user and organisation from the JWT security context.
2. `FleetFaqService` checks static product definitions without querying the model.
3. `FleetIntentRouter` scores 160 maintained question variations across 32 intents and extracts vehicle, driver, duration, and date-range entities.
4. High-confidence intents execute bounded, read-only `FleetToolRegistry` operations and validate vehicle access against the user's fleet.
5. `FleetResponseFormatter` returns simple operational answers immediately; analytical, multi-source, and low-confidence questions fall through to Qwen.
6. `FleetAiOrchestrator` sends only compact validated tool results through `AiProvider` when inference is actually needed.
7. `LlamaCppAiProvider` streams an OpenAI-compatible response from the private llama.cpp server.
8. The backend relays `meta`, `token`, `done`, `busy`, or `error` SSE events to the browser.

Responses are logged as `FAQ`, `INTENT_TOOL`, `INTENT_TOOL_WITH_LLM`, `LLM_FALLBACK`, or `CACHE`. A 30-second in-memory cache is keyed by authenticated user, organisation, intent, extracted entities, and date range. Structured follow-up context retains only the last vehicle, driver, and intent for 30 minutes.

Changing `FLEET_AI_BASE_URL` and `FLEET_AI_MODEL` is sufficient to move to a GPU-hosted OpenAI-compatible provider later.

## Supported tools

- `get_vehicle_summary`: live coordinates, speed, ignition, battery voltage, and update time.
- `get_fleet_summary`: bounded live state summary for accessible vehicles.
- `get_active_alerts`: latest unacknowledged alerts.
- `get_recent_trips`: trips from the last seven days.
- `get_fuel_consumption`: latest available fuel sensor readings.
- `get_maintenance_status`: current maintenance records.

Tools only use existing tables and repositories. Unsupported data is reported as unavailable.

## Operations copilot

`FleetAiCapabilityCatalog` groups approved reads into fleet monitoring, driver, fuel, trip, maintenance, alert, compliance, device diagnostics, incident investigation, reporting, operations, customer support, and admin diagnostics. Metadata defines access, existing role permissions, confirmation requirements, and timeout budgets. The existing roles are used unchanged: `SUPER_ADMIN`, `ADMIN`, `FLEET_MANAGER`, `DRIVER`, and `VIEWER`.

`GET /api/fleet-ai/insights` returns deterministic, tenant-scoped dashboard intelligence. Current recommendations cover prolonged offline devices, active high/critical alerts, and overdue maintenance. They include measurable reasons and suggested checks; no predictive-model claim is made.

Daily and weekly briefing questions combine bounded fleet, alert, maintenance, and fuel outputs before Qwen writes the executive summary. “What should I pay attention to?” uses the deterministic ranked recommendation engine and bypasses Qwen.

## Controlled actions

Read tools are separate from actions. `create_maintenance_ticket` is a level-3 action: proposal only, explicit confirmation by proposal ID, 15-minute expiry, manager-role enforcement, tenant validation, and an audit record. The web chat renders Confirm and Cancel buttons. Ordinary conversational replies cannot confirm an action.

Action endpoints:

- `POST /api/fleet-ai/actions/propose`
- `POST /api/fleet-ai/actions/{id}/confirm`
- `POST /api/fleet-ai/actions/{id}/cancel`

Remote immobilization, device configuration, user deletion, billing changes, and vehicle/device deletion are level-4 restricted and cannot be executed by Fleet AI.

Migration `V17__fleet_ai_action_audit.sql` adds the audit trail containing request, authenticated user and organisation, action, parameters, recommendation, confirmation state, and execution result. It never stores chain-of-thought.

## API

`POST /api/v1/assistant/chat` requires the normal bearer token and accepts:

```json
{"message":"Where is Truck 12 right now?","history":[]}
```

The response is `text/event-stream`. Token events contain JSON:

```text
event: token
data: {"content":"Truck 12 is..."}
```

`GET /api/fleet-ai/health` (also available at `/api/v1/assistant/health`) returns provider, model, reachability, streaming support, available slots, and queue depth without exposing the internal URL.

`GET /api/v1/assistant/suggestions` returns questions intentionally mapped to fast deterministic intents.

`GET /api/fleet-ai/capabilities` returns safe tool metadata for authenticated clients. It does not expose credentials or infrastructure addresses.

## Model installation

The optional `local-ai` compose profile (hosts with at least 8 GB RAM) expects the model file in `FLEET_AI_MODELS_DIR`; the 4 GB production profile uses a hosted endpoint instead (deploy/RUNBOOKS.md section 12). To install a local model manually:

```bash
mkdir -p fleet-ai/models
curl -fL -o fleet-ai/models/Qwen3-1.7B-Q4_K_M.gguf \
  https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf
```

Keep the model directory outside Git. Qwen3 4B can be used by changing the model file, model name, and download URL in `.env`; benchmark it before production use.

## Production deployment

```bash
sudo /opt/smarttracker/deploy/deploy.sh <git-sha>   # see deploy/RUNBOOKS.md
sudo /opt/smarttracker/deploy/deploy.sh --status
docker compose --profile local-ai logs -f llama-cpp
```

The llama.cpp container is attached only to the internal Docker network and has no public port mapping. The public browser communicates exclusively with the Spring backend.

For a standalone non-Docker installation, copy `deploy/fleet-ai.service` to `/etc/systemd/system/`, adjust the user/model/thread settings, then run:

```bash
systemctl daemon-reload
systemctl enable --now fleet-ai
journalctl -u fleet-ai -f
```

Benchmark `FLEET_AI_CPU_THREADS` values such as 2, 4, and 6 with the same prompt. Do not automatically consume every VPS core because telemetry, PostgreSQL, and the web API need reserved capacity.

## Environment

- `FLEET_AI_BASE_URL` (default `http://llama-cpp:8000`)
- `FLEET_AI_MODEL` (default `qwen3-1.7b`)
- `FLEET_AI_MODEL_FILE`
- `FLEET_AI_MODEL_URL`
- `FLEET_AI_MODELS_DIR`
- `FLEET_AI_CONTEXT_SIZE` (default `4096`)
- `FLEET_AI_CPU_THREADS` and `FLEET_AI_BATCH_THREADS`
- `FLEET_AI_CONNECTION_TIMEOUT_SECONDS`
- `FLEET_AI_TIMEOUT_SECONDS`
- `FLEET_AI_MAX_TOKENS`
- `FLEET_AI_MAX_CONCURRENT_REQUESTS` (default `1`)
- `FLEET_AI_MAX_QUEUE_SIZE` (default `5`)
- `FLEET_AI_QUEUE_WAIT_SECONDS` (default `5`; requests never wait indefinitely)
- `FLEET_AI_MAX_HISTORY_MESSAGES` (maximum `6`)
- `FLEET_AI_INTENT_THRESHOLD` (default `0.80`)
- `FLEET_AI_CACHE_TTL_SECONDS` (default `30`)

## Verification

Run backend tests without a live model:

```bash
./mvnw test
```

After deployment, sign in normally and verify the authenticated health endpoint, then ask for a fleet summary and a named vehicle's location. Those common requests should return without invoking llama.cpp. Ask an analytical "why" question to verify progressive Qwen tokens, and confirm that concurrent model requests receive either a bounded queue position or the clear busy response.

## CPU limitations and upgrade path

Q4_K_M and llama.cpp are significantly better suited to a CPU VPS than unquantized vLLM, but first-token latency still depends on processor generation and server contention. Keep answers and tool payloads compact. For higher concurrency, point `FLEET_AI_BASE_URL` at a private GPU vLLM service; the fleet tools, orchestrator, API, and frontend do not need to change.
