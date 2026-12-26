# Messaging Hub (Official Plugin)

Built-in unified inbox for **WhatsApp** and **Telegram** across Phone, Android TV, and Windows Desktop.

- **OS Notification Bridge:** Reads active MessagingStyle notifications, conversation shortcuts, contact deep links, and inline reply actions via `NotificationListenerService`.
- **Cross-Device Relay:** Optional encrypted MQTT relay between your Phone and paired TV/Desktop devices (disabled by default).
- **Privacy First:** TV Privacy Blur hides previews until focused and confirmed; Kids-profile blocking suppresses all threads and relay packets.
- **Optional Standalone TDLib:** Build-time opt-in (`-Psmarthomelauncher.enableTdlib=true`) keeps default APKs free of native TDLib `.so` binaries.

**Schema v2.0:** `kind: hybrid` · `removable: true` · `core_protected: false` · `platforms: android_tv, android_phone, windows`
