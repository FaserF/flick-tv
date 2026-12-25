# ADB Settings Reference

Every launcher, tuning, and ecosystem setting can be inspected, modified, or reset over ADB using `FaserfConfigReceiver`.
The receiver requires `android.permission.DUMP`, so only ADB shell or system callers can invoke it.

## Base Command

```bash
adb shell am broadcast \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD \
  --es cmd <command> [extras...]
```

Responses are returned inline in `data="..."` via `setResultData(json)` (`result=1` means success, `result=0` means error). Secret keys (`*_token`, `*_password`, `*_api_key`) can be set, and are redacted as `[REDACTED]` on read.

## Commands

| `cmd` | Extras | Description |
|---|---|---|
| `set` | `--es key <k> --es value <v>` | Validate and apply a single setting across tuning, launcher, or ecosystem stores |
| `get` | `--es key <k>` | Return the current (redacted) value for a key |
| `reset` | `--es key <k>` | Reset a single key to its default value |
| `list_settings` | — | List every setting spec with store, type, range, default, and current value |
| `apply_json` | `--es json '{...}'` | Batch-update keys across all three stores in one call |
| `dump_config` | — | Redacted ecosystem config summary |
| `dump_logs` | — | Last 40 structured log entries |
| `dump_log_counts` | — | Log counts by severity |
| `dump_errors` | — | Last 40 warning/error entries |
| `ambilight_status` | — | Current ambilight mode, running state, daily budget, and last error |
| `ambilight_calibrate` | — | Cycle each configured segment red (3 s each) to verify physical placement |
| `ambilight_restore` | — | Stop ambilight capture and restore saved pre-sync light states |
| `eye_care_status` | — | Live eye-care stage, Kelvin, dim %, driver mode, session minutes, bias-light & snoozes |
| `eye_care_test_break` | — | Display gentle break reminder overlay (`[OK]` + snooze actions for rest of day or 7 days) |
| `eye_care_cinema_pause` | — | Toggle 2-hour HDR/cinema pause (restores original colors automatically) |
| `snooze_list` | — | List active rest-of-day / 7-day alert topic snoozes |
| `snooze_clear` | `--es topic <name>` | Clear one or all alert snoozes (empty = all) |
| `insights_flush` | — | Flush distilled high-signal launcher insights to Hermes Hub PG18 `pgvector` |
| `open_overlay` | `--es target <name>` | Open `launcher`, `hermes`, `media_hub`, `settings`, `qr_login`, `wizard`, `tv_remote`, or close |

## Examples

```bash
# Scale UI text globally (+25%)
adb shell am broadcast -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD --es cmd set --es key ui_text_scale --es value 1.25

# Disable launcher navigation sounds (opt-in) and Android TV system click effects
adb shell am broadcast -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD --es cmd set --es key navigation_sound --es value off
adb shell settings put system sound_effects_enabled 0

# Enable Ambilight & check live status
adb shell am broadcast -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD --es cmd set --es key ambilight_enabled --es value true
adb shell am broadcast -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD --es cmd ambilight_status

# Calibrate segment order, then update layout if needed
adb shell am broadcast -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD --es cmd ambilight_calibrate
adb shell am broadcast -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD --es cmd set --es key ambilight_layout \
  --es value "start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0"
```

## Tuning Keys (`store=tuning`)

| Key | Type | Default | Range | Description |
|---|---|---|---|---|
| `ambilight_enabled` | bool | `false` | — | Opt-in screen-to-HA ambilight sync |
| `ambilight_segment_entities` | string | Configurable TV LED segments | — | Comma-separated HA segment entities |
| `ambilight_parent_entity` | string | `light.tv_backlight` | — | Whole-strip fallback entity when budget is low |
| `ambilight_whole_entities` | string | `light.floor_lamp` | — | Dominant-color HA lights |
| `ambilight_layout` | string | `start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0` | — | Segment-to-edge mapping |
| `ambilight_min_interval_ms` | int | `4000` | `1000..60000` | Min interval between segment sends |
| `ambilight_whole_min_interval_ms` | int | `1500` | `500..60000` | Min interval between whole-light sends |
| `ambilight_delta_e` | float | `12.0` | `1..60` | Color-change ΔE threshold |
| `ambilight_merge_delta_e` | float | `8.0` | `0..40` | Merge adjacent segments below ΔE |
| `ambilight_daily_budget` | int | `8000` | `0..100000` | Daily HA segment command cap |
| `ambilight_capture_fps` | int | `4` | `1..15` | Capture analysis frame rate |
| `ambilight_smoothing` | float | `0.35` | `0..0.95` | EMA smoothing factor |
| `ambilight_saturation_boost` | float | `1.15` | `0.5..2.0` | Saturation multiplier |
| `smart_feed_rotate_seconds` | int | `8` | `0..120` | Hero rotation interval (`0` disables) |
| `smart_feed_inline_qr` | bool | `true` | — | Show inline QR code inside Smart Feed hero |
| `ui_text_scale` | float | `1.2` | `0.8..1.6` | Global text scale multiplier |
| `ui_compact` | bool | `true` | — | Compact layout density |

## Launcher Keys (`store=launcher`)

| Key | Type | Default | Values |
|---|---|---|---|
| `navigation_sound` | enum | `off` | `soft`, `system`, `off` |
| `large_text` | bool | `false` | `true`, `false` |
| `compact_tiles` | bool | `true` | `true`, `false` |
| `show_home_assistant` | bool | `true` | `true`, `false` |
| `show_settings` | bool | `true` | `true`, `false` |
| `show_wallpaper` | bool | `true` | `true`, `false` |
| `show_weather` | bool | `true` | `true`, `false` |
| `clock24` | bool | `true` | `true`, `false` |
| `show_continue` | bool | `true` | `true`, `false` |

## Ecosystem Keys (`store=ecosystem`)

Run `--es cmd list_settings` for the full live list including `home_row_order`, `hidden_home_rows`, `home_top_spacer_dp`, `idle_fade_seconds`, `apps_only_mode`, `dynamic_color_enabled`, `form_factor_override`, `ai_assistant_provider`, `launcher_tile_hidden`, and HA/MQTT/Media Hub connection keys.
