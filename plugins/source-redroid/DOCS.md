# Redroid Virtual Notifications Plugin Documentation

Isolated virtual Android (Redroid) notification bridge with per-package mute lists and action/dismiss roundtrips.

- **Kind:** `notification_source`
- **Availability:** `default_on` (`default_enabled: true`)
- **Platforms:** `android_phone`, `android_tv`, `windows`, `web`
- **Facets:** `notification_source`

## Hooks (`plugin.js`)

- `onNotificationSourcePoll(ctx)`: Translates incoming source payloads into normalized `NotificationEnvelope` v2 items.
- `onNotificationSourceAct(action, ctx)`: Dispatches source-specific notification actions safely.
- `onNotificationSourceDismiss(item, ctx)`: Translates dismissal events back to the originating source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Bridge notifications from virtual Android testbed containers. |
| `strict_isolation` | `bool` | `true` | Keep virtual Android notifications strictly isolated from physical phone streams. |
| `mute_system_packages` | `bool` | `true` | Suppress noisy Android system, Play Store, and GMS background alerts. |
| `muted_packages` | `str` | `"android,com.android.systemui,com.android.vending,com.google.android.gms"` | Comma-separated package names excluded from polling. |
| `forward_actions` | `bool` | `true` | Relay Redroid notification actions back to the virtual device. |

## Secrets

None.
