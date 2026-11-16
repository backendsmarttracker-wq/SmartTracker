#!/usr/bin/env bash
set -euo pipefail

# ── TrackPro VPS Deploy Script ───────────────────────────────────────────────
# Usage:
#   First run:  ./deploy.sh --init
#   Updates:    ./deploy.sh

COMPOSE="docker compose -f docker-compose.prod.yml"

check_env() {
  if [ ! -f .env ]; then
    echo "❌  .env file not found."
    echo "    Copy .env.example to .env and fill in all values:"
    echo "    cp .env.example .env && nano .env"
    exit 1
  fi
}

ensure_traccar_database() {
  source .env
  if ! $COMPOSE exec -T postgres psql -U "${POSTGRES_USER:-trackpro}" -d "${POSTGRES_DB:-trackpro}" -tAc "SELECT 1 FROM pg_database WHERE datname='traccar'" | grep -q 1; then
    echo "📹  Creating Traccar database..."
    $COMPOSE exec -T postgres createdb -U "${POSTGRES_USER:-trackpro}" traccar
  fi
}

ensure_ai_model() {
  source .env
  local model_dir="${FLEET_AI_MODELS_DIR:-./fleet-ai/models}"
  local model_file="${FLEET_AI_MODEL_FILE:-Qwen3-1.7B-Q4_K_M.gguf}"
  local model_url="${FLEET_AI_MODEL_URL:-https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf}"
  mkdir -p "$model_dir"
  if [ ! -s "$model_dir/$model_file" ]; then
    echo "🤖  Downloading ${model_file}..."
    curl -fL --retry 3 -o "$model_dir/$model_file.part" "$model_url"
    mv "$model_dir/$model_file.part" "$model_dir/$model_file"
  fi
  echo "🤖  Starting llama.cpp with ${model_file}..."
  $COMPOSE up -d llama-cpp
}

install_docker() {
  if ! command -v docker &>/dev/null; then
    echo "🐳  Installing Docker..."
    curl -fsSL https://get.docker.com | sh
    sudo usermod -aG docker "$USER"
    echo "✅  Docker installed. You may need to log out and back in."
  fi
}

obtain_ssl() {
  source .env
  echo "🔒  Obtaining SSL certificate for ${DOMAIN}..."

  # Temporarily replace nginx config with HTTP-only (no ssl_certificate lines)
  # so nginx can start and serve the certbot challenge before certs exist
  cat > /tmp/certbot-bootstrap.conf << 'NGINXEOF'
server {
    listen 80;
    server_name _;
    location /.well-known/acme-challenge/ {
        root /var/www/certbot;
    }
    location / {
        return 200 'ok';
        add_header Content-Type text/plain;
    }
}
NGINXEOF

  # Mount the bootstrap config over the real one temporarily
  docker run -d --name certbot-nginx \
    -p 80:80 \
    -v /tmp/certbot-bootstrap.conf:/etc/nginx/conf.d/default.conf:ro \
    -v smarttrack-backend_certbot_www:/var/www/certbot \
    nginx:alpine

  echo "⏳  Waiting for bootstrap nginx..."
  sleep 5

  # Run certbot
  docker run --rm \
    -v smarttrack-backend_certbot_www:/var/www/certbot \
    -v smarttrack-backend_certbot_certs:/etc/letsencrypt \
    certbot/certbot certonly --webroot \
    --webroot-path=/var/www/certbot \
    --email "${CERTBOT_EMAIL}" \
    --agree-tos --no-eff-email \
    -d "${DOMAIN}"

  # Stop bootstrap nginx
  docker stop certbot-nginx && docker rm certbot-nginx

  echo "✅  SSL certificate obtained."
}

init() {
  echo "🚀  TrackPro — First-time setup"
  check_env
  install_docker

  echo "🏗️   Building and starting all services..."
  $COMPOSE pull
  $COMPOSE build --no-cache
  $COMPOSE up -d postgres redis mosquitto

  echo "⏳  Waiting for database to be ready..."
  sleep 15
  ensure_traccar_database

  ensure_ai_model
  $COMPOSE up -d traccar backend

  echo "⏳  Waiting for backend to start..."
  sleep 30

  obtain_ssl

  $COMPOSE up -d

  echo ""
  echo "✅  TrackPro is live!"
  source .env
  echo "   API:  https://${DOMAIN}/api/v1/auth/login"
  echo "   TCP:  ${DOMAIN}:5023 (GPS trackers)"
  echo "   JT808: ${DOMAIN}:5015 (dashcam telemetry/control)"
  echo "   JT1078: ${DOMAIN}:5263 (dashcam live video)"
  echo ""
  echo "   Logs:  docker compose -f docker-compose.prod.yml logs -f backend"
}

update() {
  echo "🔄  Updating TrackPro..."
  check_env

  git pull origin main

  $COMPOSE up -d postgres
  ensure_traccar_database
  $COMPOSE pull traccar
  $COMPOSE up -d traccar
  $COMPOSE build backend
  $COMPOSE up -d --no-deps backend

  # Fleet AI is optional during an application release. A model registry or
  # image download outage must not prevent telemetry, dashcam, or API updates.
  if $COMPOSE pull llama-cpp; then
    if ! ensure_ai_model; then
      echo "⚠️   Fleet AI refresh failed; keeping the existing AI container."
    fi
  else
    echo "⚠️   Fleet AI image pull failed; backend deployment completed without it."
  fi
  docker stop trackpro-ollama trackpro-vllm >/dev/null 2>&1 || true

  echo "✅  Backend updated and restarted."
  $COMPOSE ps
  echo "📹  Dashcam ports: 5015/JT808 and 5263/JT1078"
  echo "🤖  Fleet AI: llama.cpp + ${FLEET_AI_MODEL_FILE:-Qwen3-1.7B-Q4_K_M.gguf}"
}

renew_ssl() {
  echo "🔒  Renewing SSL certificates..."
  $COMPOSE run --rm certbot renew
  $COMPOSE exec nginx nginx -s reload
  echo "✅  Certificates renewed."
}

case "${1:-}" in
  --init)   init ;;
  --ssl)    renew_ssl ;;
  "")       update ;;
  *)
    echo "Usage: $0 [--init | --ssl]"
    echo "  (no args)  Pull latest and redeploy backend"
    echo "  --init     First-time full setup"
    echo "  --ssl      Renew SSL certificates"
    exit 1
    ;;
esac
