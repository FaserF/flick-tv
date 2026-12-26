# Noise Janitor & Digest Plugin Documentation

PG18 learned soft-dismisser that routes noisy alerts to `Dismissed 7d`, builds an adaptive AI Digest, and learns from `"Allow next time?"` reflex feedback.

- **Kind:** `autonomous_assistant`
- **Platforms:** `android_phone`, `android_tv`, `windows`, `web`
- **Facets:** `notification_assistant`

## Hooks (`plugin.js`)

- `onNotificationTriage(ctx)`: Soft-dismisses learned low-value notifications into `Dismissed 7d` while protecting urgent/call/alarm/OTP alerts.
- `onAssistantJob(job, ctx)`: Builds the adaptive AI Digest, prunes expired `Dismissed 7d` entries, and lists active reflex prompts.
- `onReflexFeedback(feedback, ctx)`: Applies `"Allow next time?"` decisions and emits PG18 rule upsert/clear deltas.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enable Noise Janitor & Digest |
| `soft_dismiss_days` | `int` | `7` | Retention window for `Dismissed 7d` |
| `digest_enabled` | `bool` | `true` | Group dismissed alerts into an adaptive AI Digest |
| `reflex_prompt_enabled` | `bool` | `true` | Show reversible `"Allow next time?"` prompts |
| `min_dismiss_count` | `int` | `3` | Threshold before learned soft-dismissal activates |

## Secrets

None.
