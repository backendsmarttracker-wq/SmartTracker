FROM node:24-bookworm-slim AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY package.json package-lock.json ./
RUN npm install --ignore-scripts --no-audit --no-fund
COPY . .
RUN npm run build

# Bookworm's OpenSSL 3.0 is unaffected by CVE-2026-124709 in Debian 13's 3.5 package.
# Keep native build/runtime dependencies on the same maintained distribution.
FROM node:24-bookworm-slim AS runtime
RUN apt-get update && apt-get upgrade -y --no-install-recommends && apt-get clean
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000 HOSTNAME=0.0.0.0
COPY --from=build --chown=65532:65532 /app/.next/standalone ./
COPY --from=build --chown=65532:65532 /app/.next/static ./.next/static
COPY --from=build --chown=65532:65532 /app/public ./public
USER 65532:65532
EXPOSE 3000
ENTRYPOINT ["node"]
CMD ["server.js"]
