# Google Home & Gemini Plugin — Configuration Guide

## Architecture: Phone SDK vs TV/Desktop Relay

Google's **Home APIs SDK** (`play-services-home`) runs on Android phones and tablets with Google Play Services and requires an OAuth 2.0 client registered in Google Cloud Console. Android TV and Windows Desktop consume live rooms, devices, automations, and camera events over the launcher's `PluginRelayRouter` (`googlehome` namespace) from a paired Phone, and dispatch remote commands back to it.

## OAuth 2.0 Setup

1. Create an Android OAuth 2.0 Client ID in Google Cloud Console matching your app's package name and SHA-1 signing fingerprint.
2. Enable the **HomeGraph / Home APIs** for your project and configure the OAuth consent screen.
3. Enter the Client ID in the `google_oauth_client_id` secret field inside the Plugin Store.
4. To compile with live `HomeClient` bindings, pass `-Psmarthomelauncher.enableGoogleHomeSdk=true` during the Gradle build.

## Gemini for Home Features

- **Ask Home:** Query live state in DE or EN (e.g., *"Welche Lichter sind an?"* / *"Which lights are on?"*).
- **Multi-Device Commands & Exceptions:** *"Alle Lichter außer Küche aus"* / *"Turn off all lights except kitchen"*, *"Wohnzimmer auf 30%"*.
- **Help Me Create Automations:** *"Abends um 22 Uhr Wohnzimmer aus und Haustür verriegeln"* creates a validated automation draft.
- **Home Brief & Event Search:** Summarizes active lights, unlocked locks, and camera events (*"Wurden heute Pakete geliefert?"*).
- **Optional LLM Escalation:** Provide `gemini_llm_api_key` to escalate ambiguous queries to an OpenAI-compatible endpoint; local deterministic parsing remains the fallback.

## Options

| Option | Default | Description |
|---|---|---|
| `enabled` | `true` | Enable the Google Home & Gemini plugin. |
| `enable_native_sdk` | `true` | Use native Google Home SDK / AppWidget bridge on Phone/Tablet. |
| `enable_companion_relay` | `true` | Sync state and remote commands across Phone, TV, and Desktop. |
| `enable_ha_fallback` | `true` | Fall back to Home Assistant entities when the Phone relay is offline. |
| `enable_gemini_voice` | `true` | Enable voice input and `GeminiAppBridge` VOICE/LIVE/CAMERA_LENS handoff. |
| `enable_gemini_automations` | `true` | Enable natural-language "Help me create" automation drafts. |
| `enable_camera_brief` | `true` | Show Home Brief cards and camera event search. |
| `enable_matter_commissioning` | `true` | Show the Matter "Add Device" commissioning shortcut. |

## Secrets

| Secret | Description |
|---|---|
| `google_oauth_client_id` | Google Cloud OAuth 2.0 Android Client ID for Home APIs authorization. |
| `gemini_llm_api_key` | Optional API key for OpenAI-compatible Gemini / OmniRoute query escalation. |
