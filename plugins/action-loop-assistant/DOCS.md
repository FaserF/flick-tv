# Action Loop Assistant Plugin Documentation

Extracts follow-ups, deadlines, and appointments from notifications and suggests safe autonomous phone or Home Assistant routines.

- **Kind:** `autonomous_assistant`
- **Platforms:** `android_phone`, `android_tv`, `windows`, `web`
- **Facets:** `notification_assistant`

## Hooks (`plugin.js`)

- `onNotificationTriage(ctx)`: Extracts structured `deadline`, `appointment`, and `follow_up` items plus allowlisted non-destructive phone/HA routine suggestions.
- `onAssistantJob(job, ctx)`: Executes allowlisted safe routines (blocking unsafe actions), lists open loops, and marks items complete.
- `onReflexFeedback(feedback, ctx)`: Records routine approval/denial and loop snooze/dismiss/done feedback.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enable Action Loop Assistant |
| `extract_deadlines` | `bool` | `true` | Detect deadline and due-date items |
| `extract_appointments` | `bool` | `true` | Detect meeting and appointment items |
| `extract_followups` | `bool` | `true` | Detect follow-up and callback items |
| `allow_safe_routines` | `bool` | `true` | Suggest allowlisted safe phone/HA routines |

## Secrets

None.
