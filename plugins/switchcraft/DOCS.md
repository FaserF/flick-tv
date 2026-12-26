# SwitchCraft

Windows installer analysis, silent-switch discovery, Intune packaging, and VirusTotal scanning companion. Runs inside the single SmartHome Launcher Hub container when opted in, with native execution via a local Windows agent.

- **Kind:** `virtual_app`
- **Availability:** `opt_in` (disabled by default; enabled in `faserf_default`)
- **Platforms:** `windows` (`native`), `web` (`remote_relay`)
- **Facets:** `virtual_app`, `connector_interface`

## Prerequisites & Companion Requirements

- `local_windows_agent` — required for native Windows installer execution, sandbox runs, and Winget/MSI verification. The `web` UI operates in `remote_relay` mode backed by `faserf-packaging-core`.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `false` | Enables or disables the SwitchCraft plugin. |
| `intune_tenant_id` | `str` | `""` | Microsoft Entra tenant ID for Intune packaging and upload. |
| `intune_client_id` | `str` | `""` | App registration client ID used for Microsoft Graph Intune API calls. |
| `enable_ai_helper` | `bool` | `false` | Enables optional AI-assisted silent-switch and script generation. |
| `sandbox_default_readonly` | `bool` | `true` | Opens generated Windows Sandbox definitions with read-only mapped folders by default. |

## Secrets

| Key | Description |
|---|---|
| `intune_client_secret` | Client secret paired with `intune_client_id` for Microsoft Graph Intune authentication. |
| `virustotal_api_key` | Optional VirusTotal API key for installer hash and file reputation checks. |

## Presets

| Preset | Enabled by Default |
|---|---|
| `minimal_standalone` | `false` |
| `default` | `false` |
| `faserf_default` | `true` |
