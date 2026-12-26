# Launcher OTA Updates

Canonical cross-platform `update_source` plugin for SmartHome Launcher self-updates (Android TV, Android Phone, Windows Desktop, Hub Server & Web SPA).

## Key Features

- **Channels**: `stable` (default), `beta` (pre-releases/RCs), `dev` (nightly/dev builds). Switching to `dev` automatically sets `check_interval_hours` to `4` (user-overridable).
- **Check Cadence**: Default `24h` + deferred check ~30s after launch. Configurable: `0` (manual), `4`, `6`, `12`, `24`.
- **3-Tier Auto-Update**:
  - `check_notify` (default): Notify via OS notification + in-app badge.
  - `background_download`: Download and verify SHA-256/signing key in background, then prompt to install.
  - `auto_install`: Stage verified update and silently install when idle or on exit (Android: Shizuku/Root; Windows: Inno Setup `/VERYSILENT` with 10s cancellable countdown toast).
- **Playback Deferral**: Suppresses heads-up alerts and automatic restarts while media playback is active.
- **Multi-Version Changelog**: Aggregates all releases between the installed and target version into categorized sections (*Highlights*, *Features*, *Fixes*, *Breaking*).
- **Custom Overrides**: Optional `custom_repo` (`owner/repo`) and `custom_feed_url` (signed Sparkle `appcast.xml` for Desktop).
