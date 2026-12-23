# Home Assistant Plugin Documentation

Connects SmartHome Launcher to Home Assistant dashboards, MQTT discovery entities, and the
LAN/VPN companion remote server.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Enables Home Assistant integration and smart-home controls. |
| `ha_url` | `url` | `""` | Base URL of your Home Assistant instance. |
| `mqtt_discovery_enabled` | `bool` | `true` | Publishes launcher entities over MQTT discovery. |
| `mqtt_topic_prefix` | `str` | `homeassistant` | Root MQTT discovery topic prefix. |
| `companion_port` | `int(1024,65535)` | `8765` | Local TCP port for the companion remote server. |
| `show_smart_home_tab` | `bool` | `true` | Shows the Smart Home tab in launcher navigation. |

## Secrets

- `access_token`: Home Assistant long-lived access token stored in the encrypted vault.
- `mqtt_password`: MQTT broker password stored in the encrypted vault.
