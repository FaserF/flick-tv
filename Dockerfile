# Multi-stage Dockerfile for Smart Home Launcher Super-App Hub
# Builds unified React 19 EN+DE Web PWA + Python Media Hub (FastAPI) & Hermes Hub (aiohttp) gateway.

ARG PYTHON_VERSION=3.14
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

FROM python:${PYTHON_VERSION}-slim AS python-builder
ENV PYTHONDONTWRITEBYTECODE=1 \
    PIP_NO_CACHE_DIR=1
RUN apt-get update && apt-get install -y --no-install-recommends \
      gcc \
      g++ \
      git \
      libffi-dev \
      libssl-dev \
    && rm -rf /var/lib/apt/lists/*
COPY server/requirements.txt /tmp/requirements.txt
RUN python3 -m venv /opt/venv \
    && /opt/venv/bin/pip install --upgrade pip \
    && /opt/venv/bin/pip install -r /tmp/requirements.txt

FROM python:${PYTHON_VERSION}-slim AS runtime
ENV PATH="/opt/venv/bin:$PATH" \
    PYTHONDONTWRITEBYTECODE=1 \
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
      libatomic1 \
      libstdc++6 \
      openssh-client \
      p7zip-full \
      poppler-utils \
      zipalign \
    && rm -rf /var/lib/apt/lists/*

COPY --from=node:24-slim /usr/local/bin/node /usr/local/bin/node
COPY --from=python-builder /opt/venv /opt/venv
RUN node --version

WORKDIR /srv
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
