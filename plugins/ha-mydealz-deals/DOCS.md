# MyDealz Deals Plugin Documentation

Translates Home Assistant MyDealz sensors into filtered deal alerts with min-temperature and muted-keyword controls.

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
| `enabled` | `bool` | `false` | Translate Home Assistant MyDealz deal sensors into notifications. |
| `min_temperature` | `int` | `100` | Only emit deals meeting or exceeding this MyDealz degree score. |
| `muted_keywords` | `str` | `""` | Comma-separated terms or merchants excluded from deal alerts. |
| `include_freebies` | `bool` | `true` | Allow free deals even when their temperature is below the threshold. |
| `max_items_per_poll` | `int` | `25` | Upper bound on deal notifications emitted in a single poll cycle. |

## Secrets

None.
