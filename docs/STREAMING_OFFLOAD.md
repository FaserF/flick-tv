# Streaming, FFmpeg & Jellyfin Offload Guide

Heavy media streaming, FFmpeg remux/transcoding, and rclone range-request
caching should run **outside Home Assistant Core** for predictable CPU/RAM usage.

## Recommended Topology

- **Hub & Web PWA (Single SSoT):** `ghcr.io/faserf/smarthome-launcher-hub:latest`
  (Docker Compose on a dedicated server/VM, exposed on port `8090`/`8198`).
- **Stream / rclone / FFmpeg Offload:** `FaserF/hassio-addons/nginx`
  (`stream_gateway` enabled on port `8097`) or a dedicated reverse proxy.
- **Home Assistant:** `FaserF/ha-smarthome-launcher` integration only (entities,
  Lovelace cards, sidebar panel pointing at your Hub URL). The legacy
  `hassio-addons/media-hub` add-on is retired.

## Configuration

Set `STREAM_GATEWAY_URL` on the Hub container when routing large media streams
or rclone-backed files through an external gateway:

```yaml
environment:
  - STREAM_GATEWAY_URL=http://<stream-gateway-host>:8097
```

`/api/health` exposes `"stream_gateway_configured": true|false` without leaking
internal hostnames or URLs.

## NGINX Add-on `stream_gateway` Options

In `FaserF/hassio-addons/nginx`:

- `stream_gateway.enabled: true`
- `stream_gateway.port: 8097`
- `stream_gateway.rclone_enabled: true` (optional cloud storage caching)
- `stream_gateway.cache_enabled: true`

## Why Not Inside HA Core?

- `ffmpeg`, Node.js, and QuickJS extension runtimes increase HA Core container
  size, memory footprint, and upgrade risk.
- Offloading keeps HA restarts fast while preserving smooth HTTP range seeking
  and hardware-accelerated transcoding in Docker / NGINX.

## Related Documentation

- [Web PWA & Unified Server Hub](web-and-server-hub.md) — Multi-arch Docker image, Gateway `:8198` & Node.js 24 sandbox
- [Architecture Overview](../ARCHITECTURE.md) — Full system layout
