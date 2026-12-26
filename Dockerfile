# Multi-stage Dockerfile for Smart Home Launcher Super-App Hub
# Builds unified React 19 EN+DE Web PWA + Python Media Hub (FastAPI) & Hermes Hub (aiohttp) gateway.

ARG PYTHON_VERSION=3.15
FROM --platform=$BUILDPLATFORM node:24-alpine AS web-builder
COPY app-identity.json /app-identity.json
WORKDIR /web
COPY web/package*.json web/.npmrc* ./
COPY scripts/install_frontend_with_fallback.sh /usr/local/bin/install_frontend_with_fallback.sh
RUN --mount=type=secret,id=NODE_AUTH_TOKEN \
    sh /usr/local/bin/install_frontend_with_fallback.sh /web "$(cat /run/secrets/NODE_AUTH_TOKEN 2>/dev/null || true)"
COPY server/subapps_catalog.json /server/subapps_catalog.json
COPY web/ ./
RUN npm run build

FROM python:${PYTHON_VERSION}-slim AS runtime
COPY --from=node:24-slim /usr/local/bin/node /usr/local/bin/node
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    DEBIAN_FRONTEND=noninteractive \
    HUB_HOST=0.0.0.0 \
    HUB_PORT=8198 \
    HUB_STATIC_DIR=/srv/web/dist \
    DATA_DIR=/data

LABEL org.opencontainers.image.title="Smart Home Launcher Super-App Hub" \
      org.opencontainers.image.description="Unified Web PWA, Telegram Mini App, Media Hub & Smart Home Control Center" \
      org.opencontainers.image.source="https://github.com/FaserF/smarthome-launcher" \
      org.opencontainers.image.licenses="GPL-3.0-only"

RUN apt-get update && apt-get install -y --no-install-recommends \
      apksigner \
      ca-certificates \
      curl \
      default-jre-headless \
      ffmpeg \
      gcc \
      g++ \
      git \
      libffi-dev \
      libssl-dev \
      openssh-client \
      p7zip-full \
      poppler-utils \
      zipalign \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /srv
COPY server/requirements.txt ./server/requirements.txt
RUN pip install --no-cache-dir --upgrade pip \
    && pip install --no-cache-dir -r server/requirements.txt

COPY app-identity.json ./app-identity.json
COPY server/ ./server/
COPY plugins/ ./plugins/
COPY --from=web-builder /web/dist ./web/dist

RUN mkdir -p /data && useradd -r -u 10001 -d /data hub && chown -R hub:hub /data /srv
USER hub

EXPOSE 8198
VOLUME ["/data"]
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s \
  CMD curl -fsS http://127.0.0.1:${HUB_PORT:-8198}/api/health || exit 1

CMD ["python3", "-m", "server.entrypoint"]
