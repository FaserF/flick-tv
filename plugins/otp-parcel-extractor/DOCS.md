# OTP & Parcel Extractor Plugin Documentation

Extracts 2FA/OTP codes for the active device clipboard and promotes DHL, parcel, and flight updates to Android 18 Live Updates.

- **Kind:** `autonomous_assistant`
- **Platforms:** `android_phone`, `windows`, `web`
- **Facets:** `notification_assistant`

## Hooks (`plugin.js`)

- `onNotificationTriage(ctx)`: Extracts OTP codes with TTL and promotes parcel/flight updates to Android 18 Live Update payloads.
- `onAssistantJob(job, ctx)`: Expires clipboard OTP entries and refreshes tracked Live Update progress.
- `onReflexFeedback(feedback, ctx)`: Records user allow/reject overrides per app or tracker source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enable OTP & Parcel Extractor |
| `otp_clipboard_ttl_seconds` | `int` | `120` | OTP clipboard auto-clear TTL in seconds |
| `otp_active_device_only` | `bool` | `true` | Copy OTP codes only to the active device |
| `parcel_live_updates` | `bool` | `true` | Promote parcel tracking notifications to Live Updates |
| `flight_live_updates` | `bool` | `true` | Promote flight status notifications to Live Updates |

## Secrets

None.
