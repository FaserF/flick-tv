# Plugin Architecture — Mini-OS Kernel & 36 Modular Plugins

SmartHome Launcher uses a **Mini-OS Kernel + Modular Plugin** architecture (`schema_version: "2.0"`).
Instead of shipping a monolithic launcher, the host runtime provides only the core shell, navigation chrome,
security vault, sandboxed JS engines, and the **core-protected** `app-store` plugin. Every other virtual app,
external connector, and OS system feature ships as a modular, configurable, soft-uninstallable built-in plugin.

```mermaid
flowchart TB
  subgraph Kernel["Mini-OS Kernel (Always Present)"]
    Shell["Shell & Liquid-Glass UI Chrome"]
    Registry["Plugin Registry & Facet Router"]
    Vault["E2EE Secret Vault (AES-256-GCM / HKDF-SHA256)"]
    Sync["PluginFleetSyncEngine (LWW Tombstones)"]
    Sandboxes["Mozilla Rhino 1.7.15 (JVM) & Node.js 24 (node:vm)"]
    Store["app-store (core_protected: true, removable: false)"]
  end
  subgraph Plugins["36 Official Built-In Plugins (removable: true × 35)"]
    VA["18 Virtual App / Hybrid\nmedia-hub, jellyfin, seerr, hermes-ai, ..."]
    IF["10 Interface / Connector\nmqtt-bridge, tailscale, paperless, openwrt, ..."]
    SYS["8 OS System Feature\npwa-apps, ambilight-spatial, soundscapes, ..."]
  end
  subgraph Ext["Third-Party & Reference Examples"]
    Ex["plugins/examples/* & GitHub Repositories"]
  end
  Kernel --> VA
  Kernel --> IF
  Kernel --> SYS
  Kernel --> Ex
```

---

## Core Protection & Lifecycle

| Tier | Count | `builtin` | `default_enabled` | `core_protected` | `removable` | Behavior |
| :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **Core Store** (`app-store`) | 1 | `true` | `true` | `true` | `false` | Required recovery path to reinstall or restore plugins. |
| **Official Modular Plugins** | 35 | `true` | `true` | `false` | `true` | Enabled by default; users can disable or soft-uninstall and restore anytime from `app-store`. |
| **Examples & Third-Party** | 4+ | `false` | `true` | `false` | `true` | Installed from GitHub or AI Studio; fully removable with tombstone sync. |

---

## 4-Platform Capability Model

Every plugin declares a non-empty `platforms` array from the 4 supported surfaces:

| Platform ID | Surface | Example Exclusive / Tailored Plugins |
| :--- | :--- | :--- |
| `android_tv` | Android TV / Google TV (10-ft D-Pad) | `ambilight-spatial`, `kids-profiles`, `morphe` |
| `android_phone` | Android Phone / Tablet (M3 Expressive) | `notification-blocker`, `kids-profiles`, `morphe` |
| `windows` | Windows Desktop (`.exe`, Compose + `libmpv-2.dll`) | `omnidesk-peripherals`, `ambilight-spatial` |
| `web` | React 19 Web PWA / Telegram Mini App / HA Ingress | `pwa-apps`, `media-hub`, `jellyfin`, `hermes-ai` |

Plugins whose `platforms` list omits the current runtime surface remain cataloged in `repository.json`
and sync normally across the fleet, but do not activate host hooks on unsupported devices.

---

## Soft-Uninstall & Tombstone Fleet Sync (`PluginFleetSyncEngine`)

Uninstalling a built-in (non-core) or third-party plugin performs a **soft-uninstall**:

1. Local UI surfaces, shelves, search sources, and scheduled hooks are unregistered immediately.
2. Bundled native binaries remain intact so re-enabling from `app-store` is instant and requires no APK rebuild.
3. `PluginFleetSyncEngine` emits a **Last-Write-Wins (LWW) tombstone** over `GET/POST /api/v1/launcher/plugins/sync`
   so the uninstall propagates to all paired TV, Phone, Windows Desktop, Web, and Hub devices.
4. Reinstalling the plugin clears the tombstone with a newer timestamp and restores prior configuration safely.
5. **Highest SemVer wins:** Newer plugin versions roll out automatically unless they request new `allowed_domains`,
   which pause for one-time user approval and then sync `approvedDomains` fleet-wide.

---

## E2EE Secret Storage & Domain Isolation

- **Client-side encryption:** All declared `secrets` keys are encrypted before leaving the device using
  **AES-256-GCM** with an **HKDF-SHA256** key derived from the Launcher Login token (`PluginSecretCrypto`).
- **Per-platform vaults:** Android uses `EncryptedSharedPreferences` + Android Keystore; Windows uses DPAPI;
  the server hub uses environment/vault injection.
- **Network allowlisting:** Sandboxed plugins can only contact hosts explicitly declared in `allowed_domains`.
- **Zero hardcoded credentials:** Official and example plugins contain no private domains, RFC1918/Tailscale IPs,
  or tokens — enforced by `scripts/check-privacy.py` and `scripts/check-branding.py`.

---

## Related Documentation

- [Plugin Developer Guide](plugin-developer-guide.md) — Scaffold, test, and publish a plugin
- [Plugin SPI v2.0 Reference](plugin-spi-reference.md) — Complete schema, kinds, platforms, facets, and JS hooks
- [Built-In Plugins Catalog](reference/plugins-catalog.md) — All 36 official plugins & 4 examples
