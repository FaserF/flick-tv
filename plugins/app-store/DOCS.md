# Native App Store Plugin — Configuration Guide

## Overview

The **Native App Store** plugin unifies app discovery, update tracking, and installation across Android TV, Android Phone, and Windows Desktop:

- **Google Play Intents (`enable_play_intents`)**: Safe default on Android using `market://` deep links and HTTPS Play Store fallbacks. Tracks Play update notifications via `NotificationListenerService`.
- **F-Droid (`enable_fdroid`)**: Queries the open F-Droid package API for free and open-source Android apps.
- **GitHub Releases (`enable_github_releases`)**: Discovers latest APK/APKM/EXE/MSI assets directly from public GitHub releases.
- **WinGet Desktop (`enable_winget_desktop`)**: Runs sanitized `winget` commands on Windows Desktop with strict package-ID validation.
- **Remote Fleet Relay**: Triggers remote installs and updates on paired TV/Phone devices over Companion/MQTT namespace `appstore`.

## Power-User Backend Warning (`gplayapi`)

> **WARNING — Terms of Service Risk**
>
> The optional `gplayapi` backend (`enable_gplayapi`) uses an **unofficial Google Play Store Protobuf API client** (`com.auroraoss:gplayapi`).
> Automated or third-party access to Google Play APIs may violate Google's Terms of Service and can result in **rate limiting, session revocation, or account suspension**.
>
> - It is **strictly disabled by default** (`enable_gplayapi: false`, `gplayapi_tos_accepted: false`).
> - **Both** `enable_gplayapi` and `gplayapi_tos_accepted` must be explicitly enabled before any `gplayapi` request is allowed.
> - Default auth mode is `anonymous` (Aurora token dispenser). Use a Google account (`google_account`) only at your own risk via the encrypted plugin secret vault.

## Options

| Option | Default | Description |
|---|---|---|
| `enabled` | `true` | Enables the native App Store view and search provider. |
| `enable_play_intents` | `true` | Launches official `market://` intents with HTTPS Play fallback. |
| `enable_fdroid` | `true` | Enables F-Droid catalog search and APK update checks. |
| `enable_github_releases` | `true` | Enables direct APK/EXE discovery from GitHub Releases. |
| `enable_gplayapi` | `false` | Enables the unofficial power-user `gplayapi` backend (requires ToS acceptance). |
| `gplayapi_tos_accepted` | `false` | Confirms you accept the Google Play ToS risk for `gplayapi`. |
| `gplayapi_auth_mode` | `anonymous` | `anonymous` (Aurora dispenser) or `google_account` (vault secrets). |
| `prefer_silent_installer` | `true` | Escalates installs via Shizuku, Root, or Loopback ADB when available. |
| `enable_winget_desktop` | `true` | Enables native `winget` installation on Windows Desktop. |

## Secrets

| Secret | Description |
|---|---|
| `gplay_email` | Optional Google account email used only when `gplayapi_auth_mode` is `google_account`. |
| `gplay_aas_token` | Optional Google AAS token stored encrypted in the plugin vault. |
