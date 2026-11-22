FROM node:24-bookworm-slim AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY package.json package-lock.json ./
RUN npm install --ignore-scripts --no-audit --no-fund
COPY . .
# Browser-scoped public values are compiled into the client bundle at build time (validated in next.config.ts).
ARG NEXT_PUBLIC_MAPBOX_TOKEN=""
ENV NEXT_PUBLIC_MAPBOX_TOKEN=$NEXT_PUBLIC_MAPBOX_TOKEN
RUN npm run build

# Use the same maintained OS family as the API, with only Node's runtime dependencies.
# Avoid Debian 13's affected OpenSSL 3.5 package and omit unused npm/yarn toolchains.
FROM ubuntu:24.04 AS runtime
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates libstdc++6 \
 && apt-get upgrade -y --no-install-recommends \
 && apt-get clean
COPY --from=build /usr/local/bin/node /usr/local/bin/node
# Preserve the absolute executable path used by existing Compose health checks.
RUN mkdir -p /nodejs/bin \
 && ln -s /usr/local/bin/node /nodejs/bin/node \
 && /nodejs/bin/node -e "require('node:assert/strict').equal(process.versions.node.split('.')[0], '24'); require('node:crypto').randomBytes(16)"
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000 HOSTNAME=0.0.0.0
COPY --from=build --chown=65532:65532 /app/.next/standalone ./
COPY --from=build --chown=65532:65532 /app/.next/static ./.next/static
COPY --from=build --chown=65532:65532 /app/public ./public
USER 65532:65532
EXPOSE 3000
ENTRYPOINT ["node"]
CMD ["server.js"]
