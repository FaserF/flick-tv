# Google Home & Gemini (Official Plugin)

Built-in Google Home integration with **Gemini for Home** natural-language queries, multi-device commands with exception clauses, "Help me create" automations, camera Home Brief summaries, and Matter commissioning.

- **Phone/Tablet:** Uses optional Google Play Services Home APIs (`play-services-home`) when built with `-Psmarthomelauncher.enableGoogleHomeSdk=true`, plus Google Home AppWidget shortcuts and Matter commissioning intents.
- **Android TV & Desktop:** Receives live structures, devices, automations, and camera events from the paired Phone via the encrypted `PluginRelayRouter` namespace `googlehome` (with optional Home Assistant fallback).
- **Gemini for Home:** Supports DE/EN voice & text commands, `GeminiAppBridge` VOICE / LIVE / CAMERA_LENS handoff, automation draft creation, and optional OpenAI-compatible LLM escalation.

**Schema v2.0:** `kind: hybrid` · `removable: true` · `core_protected: false` · `platforms: android_tv, android_phone, windows`
