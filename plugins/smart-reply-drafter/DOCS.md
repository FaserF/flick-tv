# Smart Reply Drafter Plugin Documentation

Context-aware reply drafter for substantive messaging notifications (>3 words). Never auto-sends and skips filler messages.

- **Kind:** `autonomous_assistant`
- **Platforms:** `android_phone`, `windows`, `web`
- **Facets:** `notification_assistant`

## Hooks (`plugin.js`)

- `onNotificationTriage(ctx)`: Filters for substantive messages (>3 words, non-filler) and returns reviewable drafts with `auto_send: false`.
- `onAssistantJob(job, ctx)`: Regenerates or discards drafts and hard-blocks automatic sending.
- `onReflexFeedback(feedback, ctx)`: Stores sender suppression rules and preferred reply tone feedback.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enable Smart Reply Drafter |
| `min_word_count` | `int` | `4` | Minimum words required (>3 enforced) |
| `never_auto_send` | `bool` | `true` | Hard-enforce manual review before sending |
| `skip_filler_messages` | `bool` | `true` | Skip filler acknowledgments |
| `max_drafts` | `int` | `2` | Maximum drafts per notification |

## Secrets

None.
