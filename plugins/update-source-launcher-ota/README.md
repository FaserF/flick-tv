# Launcher OTA Updates

Canonical plugin configuring SmartHome Launcher self-updates across Android TV, Android Phone, Windows Desktop, and Web/Hub.

- Default channel: `stable` (`check_interval_hours: 24`)
- Switching channel to `dev` automatically switches checks to every `4h`
- Supports `check_notify`, `background_download`, and `auto_install` policies with silent installation where available
- Full SHA-256 and signature verification on Android and Windows
