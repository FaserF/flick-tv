# MQTT Bridge Plugin Documentation

Home Assistant MQTT Auto-Discovery publisher exposing device sensors, switches, and media controls.

- **Kind:** `interface`
- **Platforms:** `android_tv`, `android_phone`, `windows`, `web`
- **Facets:** `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable MQTT Bridge |
| `broker_host` | `str` | `""` | Broker Host |
| `broker_port` | `int(1,65535)` | `1883` | Broker Port |

## Secrets

- `mqtt_password`: Encrypted mqtt password stored in the platform vault.
