# Native App Store (Official Plugin)

Unified Google TV-style App Store for Android TV, Android Phone, and Windows Desktop.

- **Standard Backends (Enabled by Default):** Google Play `market://` intents, F-Droid API, GitHub Releases APK/EXE discovery, and Windows `winget`.
- **Silent Install Escalation:** Supports Android `PackageInstaller` split-APK sessions with optional escalation via Shizuku, Root, or Loopback ADB.
- **Remote Fleet Installs:** Push install and update requests from Desktop to paired TV or Phone devices via MQTT/Companion (`appstore` relay namespace).
- **Power-User Mode (Opt-In):** Optional `com.auroraoss:gplayapi` direct backend, strictly blocked unless both `enable_gplayapi` and `gplayapi_tos_accepted` are explicitly enabled.

**Schema v2.0:** `kind: virtual_app` · `removable: false` · `core_protected: true` · `platforms: android_tv, android_phone, windows, web`
