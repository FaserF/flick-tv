# Messaging Hub Plugin — Configuration Guide

## Overview

Messaging Hub aggregates WhatsApp and Telegram conversations from:

1. **OS Notifications & Shortcuts** on Android (inline reply and mark-as-read via `RemoteInput`).
2. **Cross-Device Synergy Relay** over MQTT namespace `messaging` (Phone to TV/Desktop).
3. **Optional Standalone TDLib** for Telegram when compiled with `-Psmarthomelauncher.enableTdlib=true`.

## Options

| Option | Default | Description |
|---|---|---|
| `enabled` | `true` | Enable the Messaging Hub plugin and home shelf. |
| `enable_whatsapp` | `true` | Include WhatsApp and WhatsApp Business conversations. |
| `enable_telegram` | `true` | Include Telegram, Telegram X, and Nekogram conversations. |
| `enable_inline_reply` | `true` | Allow sending inline replies via Notification `RemoteInput` or relay. |
| `enable_cross_device_relay` | `false` | Mirror threads and dispatch replies across paired devices. |
| `tv_privacy_mode` | `true` | Blur sender and message previews on Android TV until focused and confirmed. |
| `block_in_kids_profile` | `true` | Hide all conversations and reject relay commands when Kids profile is active. |
| `enable_tdlib_standalone` | `false` | Enable standalone Telegram TDLib driver (requires TDLib build flag and API credentials). |
| `allowed_relay_devices` | `""` | Comma-separated allowlist of paired device IDs permitted to relay messages. |

## Secrets

| Secret | Required For | Description |
|---|---|---|
| `telegram_api_id` | TDLib standalone mode | Telegram application `api_id` from your developer account. |
| `telegram_api_hash` | TDLib standalone mode | Telegram application `api_hash` from your developer account. |

## Permissions

- Grant **Notification Access** in Android Settings for live OS notification reading and inline replies.
- Keep `enable_cross_device_relay` disabled unless you explicitly pair trusted TV or Desktop devices in `allowed_relay_devices`.
