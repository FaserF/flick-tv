# KaderManager Events Plugin Documentation

Team event and comment translator for HA KaderManager with read_only and full_access capability probing.

- **Kind:** `notification_source`
- **Availability:** `opt_in` (`default_enabled: false`)
- **Platforms:** `android_phone`, `android_tv`, `windows`, `web`
- **Facets:** `notification_source`

## Hooks (`plugin.js`)

- `onNotificationSourcePoll(ctx)`: Translates incoming source payloads into normalized `NotificationEnvelope` v2 items.
- `onNotificationSourceAct(action, ctx)`: Dispatches source-specific notification actions safely.
- `onNotificationSourceDismiss(item, ctx)`: Translates dismissal events back to the originating source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `false` | Translate team events and comments from Home Assistant KaderManager. |
| `access_mode` | `list(read_only\|full_access)` | `read_only` | Select read_only or full_access depending on probed write capability. |
| `include_events` | `bool` | `true` | Emit notifications for trainings, matches, and schedule updates. |
| `include_comments` | `bool` | `true` | Emit notifications for new team comments and replies. |
| `remind_unanswered` | `bool` | `true` | Elevate unanswered RSVP reminder alerts to priority 4. |

## Secrets

None.
