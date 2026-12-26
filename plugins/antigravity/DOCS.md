# Antigravity Agents Plugin — Configuration Guide

## Prerequisites

1. Configure and enable the official **Home Assistant** plugin (`ha_url` and `access_token`).
2. Install `ha-agy-headless` in Home Assistant.

## Options

| Option | Default | Description |
|---|---|---|
| `enabled` | `false` | Opt-in control center on TV (`Agents` tab) and Pixel (`Agents` app, At-a-Glance pill, `-1` card). |
| `agy_skin_mascot_enabled` | `true` | Opt-out Zero-G atmospheric backdrop, animated mascot, and greeting pill inside the AGY view. |
| `show_onboarding_tips` | `true` | Shows subtle progressive tips on your first visits. Auto-retires after completion or dismissal. |
| `global_companion_enabled` | `false` | Opt-in global Tamagotchi companion across the launcher and built-in apps. |
| `companion_ai_quips_enabled` | `true` | Optional short AI quips via Home Assistant / OmniRoute when interacting with the companion. |
| `proactive_alerts_enabled` | `true` | Alerts for approval requests or quota exhaustion (automatically muted during Cinema/Video playback). |
| `local_android_node_enabled` | `true` | Enables local `127.0.0.1:7681` AVF Debian control and 1-click onboarding on Android 17+ devices. |
| `default_mode` | `"standard"` | Default execution mode (`standard`, `plan`, `fswarm`, `swarm-review`, `deep-sharded`, `goal`, `relay-omniroute`, `relay-agx`, `relay-paseo`). |
| `relay_fallback` | `"off"` | Optional emergency quota fallback relay (`off`, `omniroute`, `agx`, `paseo`). |

## Secrets

No extra secrets are required; all Home Assistant communication reuses the `homeassistant` plugin credentials.
