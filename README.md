<!-- readme:header-start -->
<!-- ha-marketplace:exclude-start -->
<p align="center">
  <img src="https://opengraph.githubassets.com/1/FaserF/smarthome-launcher" alt="smarthome-launcher Banner" width="100%">
</p>
<!-- ha-marketplace:exclude-end -->

# smarthome-launcher

<!-- ha-marketplace:exclude-start -->
[![CI](https://img.shields.io/github/actions/workflow/status/FaserF/smarthome-launcher/ci.yml?label=CI&style=flat-square)](https://github.com/FaserF/smarthome-launcher/actions/workflows/ci.yml)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/smarthome-launcher?style=flat-square)](https://github.com/FaserF/smarthome-launcher/releases)
[![License](https://img.shields.io/github/license/FaserF/smarthome-launcher.svg?style=flat-square)](LICENSE)
<!-- ha-marketplace:exclude-end -->

## 🧭 Quick Links

[📖 Repository](https://github.com/FaserF/smarthome-launcher) · [✨ Features](#-features) · [📦 Installation](#-installation) · [🐛 Issues](https://github.com/FaserF/smarthome-launcher/issues) · [🛡️ Security](SECURITY.md) · [🤝 Contributing](#-contributing) · [❤️ Support](#-support-this-project) · [📄 License](#-license)
<!-- readme:header-end -->

<!-- readme:auto-start -->

## 🏗️ Architecture Overview

Standardized FaserF `generic` repository.

- **Type:** `generic`
- **Repository:** `https://github.com/FaserF/smarthome-launcher`
- **Detected CLI Flags:** 9 option(s)

## 📋 Prerequisites

- Git

## 🚀 Quickstart

```bash
git clone https://github.com/FaserF/smarthome-launcher.git
cd smarthome-launcher
```

## ⚙️ Configuration

| Flag | Scope | Type | Description |
| :--- | :--- | :--- | :--- |
| `--ha-port` | `cli` | `option` | Detected CLI option |
| `--host` | `cli` | `option` | Detected CLI option |
| `--hub-port` | `cli` | `option` | Detected CLI option |
| `--jellyfin-port` | `cli` | `option` | Detected CLI option |
| `--plugins-dir` | `cli` | `option` | Detected CLI option |
| `--port` | `cli` | `option` | Detected CLI option |
| `--ready-file` | `cli` | `option` | Detected CLI option |
| `--root` | `cli` | `option` | Detected CLI option |
| `--self-test` | `cli` | `option` | Detected CLI option |

## 🔗 Automatic FaserF Ecosystem Connectors

| Connector | Protocol | Integration |
| :--- | :--- | :--- |
| **FaserF Repo Template** | `github-actions` | Standardized CI, releases, security scanning & parity checks |

## 🛠️ Troubleshooting

- Check application / Home Assistant logs with `debug` logging enabled.
- Verify `/api/health` returns `200 OK` (for services/add-ons with a web backend).
- Open an issue at `https://github.com/FaserF/smarthome-launcher/issues` with redacted diagnostics.

<!-- readme:auto-end -->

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
