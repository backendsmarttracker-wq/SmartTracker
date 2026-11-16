# Fleet AI deployment

Smart Tracker Fleet AI runs entirely inside the production Docker network. The web app calls the authenticated TrackPro API, which builds a tenant-scoped fleet snapshot and sends it to DeepSeek through Ollama. Ollama is not exposed publicly.

## VPS environment

Add these values to `.env`:

```dotenv
TRACKPRO_AI_ENABLED=true
TRACKPRO_AI_MODEL=deepseek-r1:1.5b
```

`deepseek-r1:1.5b` is the default for low-memory servers. A larger model can be selected later if the VPS has enough free RAM and swap.

## Deploy

```bash
cd /root/smarttrack-backend
bash deploy.sh
```

The deployment starts Ollama, downloads the configured model into a persistent Docker volume, rebuilds the backend, and restarts it.

## Verify

```bash
docker compose -f docker-compose.prod.yml ps
docker exec trackpro-ollama ollama list
docker logs --since=5m trackpro-ollama
docker logs --since=5m trackpro-backend | grep -i "assistant\|ollama\|deepseek\|error"
```

Fleet AI is read-only. It can analyse the authenticated user's accessible assets, latest telemetry, and recent alerts, but it cannot issue device commands or change fleet records.
