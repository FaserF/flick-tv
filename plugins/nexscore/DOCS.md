# NexScore

All-in-one tabletop game night companion combining 10 scoreboard engines (including indoor DVV/BVV and Beach Volleyball with referee hand signals, signatures, and PDF export), 7 AI-bot digital tabletop simulators, 4 bilingual party decks (SipDeck, BuzzTap, WayQuest with TTS, FactQuest with source links), a 4-variant Sudoku suite with a 20-level campaign, and 5-digit WebSocket room multiplayer via the Hub.

- **Kind:** `virtual_app`
- **Category:** `games`
- **Availability:** `opt_in` (disabled by default; enabled in `faserf_default`)
- **Platforms:** `android_tv` (`native`), `android_phone` (`native`), `windows` (`native`), `web` (`native`)
- **Facets:** `virtual_app`, `home_shelves`
- **Core Package:** `de.faserf:nexscore-core:11.1.0`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `false` | Enables or disables the NexScore plugin. |
| `adult_mode_enabled` | `bool` | `false` | Unlocks 18+ party cards in SipDeck and BuzzTap. |
| `default_language` | `str` | `en` | Preferred deck language (`en` or `de`). |
| `enable_tts` | `bool` | `true` | Enables spoken card prompts for WayQuest using platform Text-to-Speech. |
| `enable_multiplayer_sync` | `bool` | `true` | Enables 5-digit room host/join synchronization over WebSocket. |
| `hub_ws_url` | `str` | `""` | Optional Hub WebSocket endpoint override for multiplayer rooms. |

## Presets

| Preset | Enabled by Default |
|---|---|
| `minimal_standalone` | `false` |
| `default` | `false` |
| `faserf_default` | `true` |
