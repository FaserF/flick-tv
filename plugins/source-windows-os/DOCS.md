# Windows OS Notifications Plugin Documentation

Translates Windows Toast and Action Center notifications into NotificationEnvelope v2 with tag deduplication and dismiss sync.

- **Kind:** `notification_source`
- **Availability:** `default_on` (`default_enabled: true`)
- **Platforms:** `windows`, `web`
- **Facets:** `notification_source`

## Hooks (`plugin.js`)

- `onNotificationSourcePoll(ctx)`: Translates incoming source payloads into normalized `NotificationEnvelope` v2 items.
- `onNotificationSourceAct(action, ctx)`: Dispatches source-specific notification actions safely.
- `onNotificationSourceDismiss(item, ctx)`: Translates dismissal events back to the originating source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Poll and normalize Windows Action Center toast notifications. |
| `include_toast_history` | `bool` | `true` | Include persisted toast entries from the Windows Action Center history. |
| `forward_actions` | `bool` | `true` | Expose interactive toast buttons and text inputs inside the mesh. |
| `dedupe_by_tag` | `bool` | `true` | Drop duplicate toast updates sharing the same group and tag key. |
| `sync_dismiss` | `bool` | `true` | Remove dismissed notifications from Windows Action Center. |

## Secrets

None.
