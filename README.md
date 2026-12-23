<!-- readme:header-start -->
<!-- ha-marketplace:exclude-start -->
<p align="center">
  <img src="https://opengraph.githubassets.com/1/FaserF/smarthome-launcher" alt="smarthome-launcher Banner" width="100%">
</p>
<!-- ha-marketplace:exclude-end -->

# smarthome-launcher

<!-- ha-marketplace:exclude-start -->
[![CI](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml/badge.svg)](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/smarthome-launcher?style=flat-square)](https://github.com/FaserF/smarthome-launcher/releases)
[![License](https://img.shields.io/github/license/FaserF/smarthome-launcher.svg?style=flat-square)](LICENSE)
[![Hermes Agent](https://img.shields.io/badge/managed_by-Hermes_Fleet_AI-blue.svg)](https://github.com/apps/faserf-hermes-agent)
<!-- ha-marketplace:exclude-end -->

## 🧭 Quick Links

| | | | |
| :--- | :--- | :--- | :--- |
| [📖 Repository](https://github.com/FaserF/smarthome-launcher) | [✨ Features](#-features) | [📦 Installation](#-installation) | [🐛 Issues](https://github.com/FaserF/smarthome-launcher/issues) |
| [🛡️ Security](SECURITY.md) | [🤝 Contributing](#-contributing) | [❤️ Support](#-support-this-project) | [📄 License](#-license) |
<!-- readme:header-end -->

<!-- readme:custom-start -->
<!-- ha-marketplace:exclude-end -->

A fast, modular Android TV & Google TV launcher (`de.fabiseitz.launcher`) with a Google TV-style 5-tab interface (`For you`, `Movies & TV`, `Home Assistant`, `Hermes`, `Apps`), Home Assistant MQTT Auto-Discovery, dual notifications, on-device local ADB loopback, 4 managed updaters, Hermes Agent ambient `DreamService`, hybrid Media Hub integration (Jellyfin, Jellyfin IPTV, Seerr, SmartTube, Plezy), and centralized `repo-template` v8 logging.

---

## Features

- **Google TV-style 5-tab shell:** `For you` (Live Hero Continue Watching + dynamic 12-app dock + `All Apps`), `Movies & TV` (Jellyfin, IPTV, Seerr, SmartTube, Plezy), `Home Assistant` (controls, scenes, dashboards), `Hermes` (system inspector, APK/file browser, screensaver), and `Apps` (Pin to Home / Move to All Apps).
- **Dynamic 12-app default layout:** Automatically resolves only installed apps in order (Launcher virtual app → SmartTube/YouTube → Plezy/Jellyfin/Emby/Plex/Netflix → Spotify → Disney+ → Prime Video → Google Play Store virtual app → ZDF → ARD → Twitch → SoundCloud → YouTube Music), with every other app placed in `All Apps`.
- **Full Home Assistant MQTT Auto-Discovery:** Replaces legacy `androidtv` (ADB) & `androidtv_remote` with `notify` (overlay + native Android TV Notification Center), `media_player`, `remote`, 4 actionable `update` entities (`os`, `launcher`, `smarttube`, aggregated `play_store`), `text`, `button`, `sensor`, and `binary_sensor`.
- **On-device local ADB loopback (`dadb`):** Unattended `pm install -r`, key events, text entry, and Wake-on-LAN MAC discovery on `127.0.0.1:5555`.
- **Centralized `repo-template` v8 ecosystem & logging:** Unified redacted JSON logger (`FaserfLogger`), HA Auth (OIDC/PKCE + TV QR pairing), mutual MQTT/mDNS discovery, and signed APK CI builds with Baseline Profiles & 16 KB alignment.

---

## Credits & Upstream Attribution

- Built on top of the MIT-licensed upstream launcher [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv).
- UX inspired by Google TV and Projectivy Launcher.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices.
<!-- readme:custom-end -->

<!-- readme:install-start -->
## 📦 Installation

```bash
git clone https://github.com/FaserF/smarthome-launcher.git
cd smarthome-launcher
```
<!-- readme:install-end -->

<!-- readme:support-start -->
## ❤️ Support This Project

> I maintain this project in my **free time** — bug hunting, new features, and testing on real hardware. Every donation helps keep open-source projects independent and 100% free.

<div align="center">

[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on-GitHub-%23EA4AAA?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF)&nbsp;&nbsp;
[![PayPal](https://img.shields.io/badge/Donate%20via-PayPal-%2300457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/FaserF)

</div>

More sponsorship options: [https://github.com/sponsors/FaserF](https://github.com/sponsors/FaserF)
<!-- readme:support-end -->

<!-- readme:footer-start -->
## 🤖 Autonomous Agent Commands

Interact with `faserf-hermes-agent[bot]` in issues and pull requests:

- `@faserf-hermes-agent review` — Request an on-demand automated code review.
- `@faserf-hermes-agent resolve` — Request autonomous investigation and bugfix PR generation.
- `@faserf-hermes-agent help` — Display supported commands and capabilities.

## 🤝 Contributing

Contributions, issues, and feature requests are welcome via the [issues page](https://github.com/FaserF/smarthome-launcher/issues).

## 📄 License

Distributed under the [MIT License](LICENSE).
<!-- readme:footer-end -->
