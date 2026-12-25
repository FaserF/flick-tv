//! Logitech Mouse and Peripheral integration for Home Assistant via HID++.
//!
//! Provides battery telemetry, adjustable DPI, SmartShift ratchet/free-spin toggle,
//! and sensitivity for Logitech mice (such as Logitech MX Master 3 and G-series)
//! without requiring OpenLogi or Logitech Options+ to be installed.

use serde::{Deserialize, Serialize};
use std::sync::Arc;
use tokio::sync::RwLock;
use tracing::{debug, info, warn};

use openlogi_hid::host;
use openlogi_hid::{
    DeviceRoute, Dpi, SmartShiftAutoDisengage, SmartShiftMode, SmartShiftStatus,
    SmartShiftThreshold,
};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LogitechMouseStatus {
    pub name: String,
    pub model_id: String,
    pub serial: Option<String>,
    pub unit_id: Option<String>,
    pub battery_pct: u8,
    pub is_charging: bool,
    pub battery_status_str: String,
    pub current_dpi: Option<u16>,
    pub min_dpi: u16,
    pub max_dpi: u16,
    pub dpi_step: u16,
    pub smartshift_active: bool,
    pub smartshift_mode: String, // "Ratchet" or "Free"
    pub smartshift_sensitivity: u8,
    pub scroll_inverted: bool,
    pub online: bool,
    pub led_on: bool,
    pub led_brightness: u8,
    pub led_color: String,
    pub led_rgb_supported: bool,
    pub firmware_version: String,
}

impl Default for LogitechMouseStatus {
    fn default() -> Self {
        Self {
            name: String::from("Logitech MX Master 3"),
            model_id: String::from("b023"),
            serial: None,
            unit_id: Some(String::from("5269ad64")),
            battery_pct: 50,
            is_charging: false,
            battery_status_str: String::from("Discharging"),
            current_dpi: Some(1000),
            min_dpi: 200,
            max_dpi: 4000,
            dpi_step: 50,
            smartshift_active: true,
            smartshift_mode: String::from("Ratchet"),
            smartshift_sensitivity: 10,
            scroll_inverted: false,
            online: true,
            led_on: true,
            led_brightness: 255,
            led_color: String::from("#00E5FF"),
            led_rgb_supported: false,
            firmware_version: String::from("19.1.15"),
        }
    }
}

pub struct LogitechController {
    route: DeviceRoute,
    pub status: Arc<RwLock<LogitechMouseStatus>>,
}

impl LogitechController {
    pub fn new_direct(vendor_id: u16, product_id: u16) -> Self {
        Self {
            route: DeviceRoute::Direct {
                vendor_id,
                product_id,
            },
            status: Arc::new(RwLock::new(LogitechMouseStatus::default())),
        }
    }

    pub fn new_with_route(route: DeviceRoute) -> Self {
        Self {
            route,
            status: Arc::new(RwLock::new(LogitechMouseStatus::default())),
        }
    }

    /// Discover connected Logitech mouse routes on the host.
    pub async fn discover_best_route() -> Option<DeviceRoute> {
        // First check inventory
        if let Ok(inventory) = host::enumerate().await {
            for inv in inventory {
                for paired in &inv.paired {
                    let codename = paired.codename.as_deref().unwrap_or("Unknown");
                    debug!(
                        "Discovered paired Logitech device: slot {}, codename: {}",
                        paired.slot, codename
                    );
                    if (codename.to_lowercase().contains("mx master")
                        || codename.to_lowercase().contains("mouse"))
                        && let Some(route) = DeviceRoute::for_slot(&inv, paired.slot)
                    {
                        return Some(route);
                    }
                }
            }
        }

        // Check standalone / direct devices
        if let Ok(standalones) = host::enumerate_standalone().await {
            for s in standalones {
                debug!(
                    "Discovered standalone Logitech device: {} ({:04x}:{:04x})",
                    s.display_name, s.address.vendor_id, s.address.product_id
                );
                if s.display_name.to_lowercase().contains("mx master")
                    || s.display_name.to_lowercase().contains("mouse")
                    || s.address.product_id == 0xb023
                {
                    return Some(DeviceRoute::Direct {
                        vendor_id: s.address.vendor_id,
                        product_id: s.address.product_id,
                    });
                }
            }
        }

        // Default fallback to direct MX Master 3 over BLE/USB if present
        Some(DeviceRoute::Direct {
            vendor_id: 0x046d,
            product_id: 0xb023,
        })
    }

    /// Refresh full status from mouse over HID++.
    pub async fn refresh(&self) -> Result<LogitechMouseStatus, String> {
        let mut status = self.status.read().await.clone();

        // 1. Read battery
        match host::read_battery_raw(&self.route).await {
            Ok(raw) => {
                debug!("Logitech battery raw: {}", raw);
                status.online = true;
                if let Some(pct_pos) = raw.find('%') {
                    let num_part = &raw[..pct_pos].trim();
                    if let Some(last_word) = num_part.split_whitespace().last()
                        && let Ok(pct) = last_word.parse::<u8>()
                    {
                        status.battery_pct = pct;
                    }
                }
                status.is_charging = raw.to_lowercase().contains("charging")
                    && !raw.to_lowercase().contains("discharging");
                status.battery_status_str = if status.is_charging {
                    "Charging".to_string()
                } else {
                    "Discharging".to_string()
                };
            }
            Err(e) => {
                let err_str = format!("{e:?}");
                if err_str.contains("DeviceUnreachable") {
                    debug!("Logitech mouse asleep / unreachable: {err_str}");
                } else {
                    warn!("Failed to read Logitech battery: {err_str}");
                }
            }
        }

        // 2. Read DPI
        match host::get_dpi_info(&self.route).await {
            Ok(dpi_info) => {
                status.current_dpi = Some(dpi_info.current.into_inner());
                status.min_dpi = dpi_info.capabilities.min().into_inner();
                status.max_dpi = dpi_info.capabilities.max().into_inner();
                status.dpi_step = dpi_info.capabilities.step_hint().into_inner();
                debug!(
                    "Logitech DPI: current={}, min={}, max={}, step={}",
                    status.current_dpi.unwrap_or(0),
                    status.min_dpi,
                    status.max_dpi,
                    status.dpi_step
                );
            }
            Err(e) => {
                let err_str = format!("{e:?}");
                if err_str.contains("DeviceUnreachable") {
                    debug!("Logitech mouse asleep / unreachable: {err_str}");
                } else {
                    warn!("Failed to read Logitech DPI info: {err_str}");
                }
                if let Ok(dpi) = host::get_dpi(&self.route).await {
                    status.current_dpi = Some(dpi.into_inner());
                }
            }
        }

        // 3. Read SmartShift
        match host::get_smartshift_status(&self.route).await {
            Ok(ss) => {
                status.smartshift_mode = match ss.mode {
                    SmartShiftMode::Free => "Free".to_string(),
                    SmartShiftMode::Ratchet => "Ratchet".to_string(),
                };
                status.smartshift_active = ss.mode == SmartShiftMode::Ratchet;
                status.smartshift_sensitivity = match ss.auto_disengage {
                    SmartShiftAutoDisengage::Threshold(t) => t.into_inner(),
                    SmartShiftAutoDisengage::Permanent => 255,
                };
                debug!(
                    "Logitech SmartShift: mode={}, sens={}",
                    status.smartshift_mode, status.smartshift_sensitivity
                );
            }
            Err(e) => {
                let err_str = format!("{e:?}");
                if err_str.contains("DeviceUnreachable") {
                    debug!("Logitech mouse asleep / unreachable: {err_str}");
                } else {
                    warn!("Failed to read Logitech SmartShift: {err_str}");
                }
            }
        }

        // 4. Probe HID++ lighting feature support (0x8070 / 0x8071 / 0x1982)
        if let Ok(feats) = host::dump_features(&self.route).await {
            status.led_rgb_supported = feats.iter().any(|f| {
                let id = f.id;
                id == 0x8070 || id == 0x8071 || id == 0x1982
            });
        }

        *self.status.write().await = status.clone();
        Ok(status)
    }

    /// Set mouse DPI
    pub async fn set_dpi(&self, dpi_val: u16) -> Result<(), String> {
        let dpi = Dpi::new(dpi_val);
        info!("Setting Logitech mouse DPI to {}", dpi_val);
        host::set_dpi(&self.route, dpi)
            .await
            .map_err(|e| format!("Failed to set DPI: {:?}", e))?;

        let mut st = self.status.write().await;
        st.current_dpi = Some(dpi_val);
        Ok(())
    }

    /// Set SmartShift mode ("Ratchet" or "Free")
    pub async fn set_smartshift_mode(&self, mode_str: &str) -> Result<(), String> {
        let current_ss =
            host::get_smartshift_status(&self.route)
                .await
                .unwrap_or(SmartShiftStatus {
                    mode: SmartShiftMode::Ratchet,
                    auto_disengage: SmartShiftAutoDisengage::Permanent,
                    tunable_torque: None,
                });

        let target_mode = match mode_str.to_lowercase().as_str() {
            "free" | "freespin" | "free-spin" => SmartShiftMode::Free,
            _ => SmartShiftMode::Ratchet,
        };

        let new_status = SmartShiftStatus {
            mode: target_mode,
            auto_disengage: current_ss.auto_disengage,
            tunable_torque: current_ss.tunable_torque,
        };

        info!("Setting Logitech SmartShift mode to {:?}", target_mode);
        host::set_smartshift(&self.route, new_status)
            .await
            .map_err(|e| format!("Failed to set SmartShift mode: {:?}", e))?;

        let mut st = self.status.write().await;
        st.smartshift_mode = match target_mode {
            SmartShiftMode::Free => "Free".to_string(),
            SmartShiftMode::Ratchet => "Ratchet".to_string(),
        };
        st.smartshift_active = target_mode == SmartShiftMode::Ratchet;
        Ok(())
    }

    /// Set SmartShift auto-disengage sensitivity (1..=254 threshold, 255 permanent)
    pub async fn set_smartshift_sensitivity(&self, sens: u8) -> Result<(), String> {
        let current_ss =
            host::get_smartshift_status(&self.route)
                .await
                .unwrap_or(SmartShiftStatus {
                    mode: SmartShiftMode::Ratchet,
                    auto_disengage: SmartShiftAutoDisengage::Permanent,
                    tunable_torque: None,
                });

        let auto_disengage = if sens == 255 || sens == 0 {
            SmartShiftAutoDisengage::Permanent
        } else {
            match SmartShiftThreshold::try_new(sens) {
                Ok(t) => SmartShiftAutoDisengage::Threshold(t),
                Err(_) => SmartShiftAutoDisengage::Permanent,
            }
        };

        let new_status = SmartShiftStatus {
            mode: current_ss.mode,
            auto_disengage,
            tunable_torque: current_ss.tunable_torque,
        };

        info!("Setting Logitech SmartShift sensitivity to {}", sens);
        host::set_smartshift(&self.route, new_status)
            .await
            .map_err(|e| format!("Failed to set SmartShift sensitivity: {:?}", e))?;

        let mut st = self.status.write().await;
        st.smartshift_sensitivity = sens;
        Ok(())
    }

    /// Toggle natural scrolling / scroll wheel inversion via HID++ `0x2121`
    pub async fn set_scroll_inversion(&self, inverted: bool) -> Result<(), String> {
        info!("Setting Logitech scroll inversion to {}", inverted);
        host::set_scroll_inversion(&self.route, inverted)
            .await
            .map_err(|e| format!("Failed to set scroll inversion: {:?}", e))?;
        let mut st = self.status.write().await;
        st.scroll_inverted = inverted;
        Ok(())
    }

    /// Set or update the Logitech mouse LED state, brightness, and (for RGB mice) color.
    pub async fn set_led(
        &self,
        on: Option<bool>,
        brightness: Option<u8>,
        color_hex: Option<&str>,
    ) -> Result<LogitechMouseStatus, String> {
        let mut st = self.status.write().await;
        if let Some(v) = on {
            st.led_on = v;
        }
        if let Some(b) = brightness {
            st.led_brightness = b;
        }
        if let Some(hex) = color_hex
            && crate::ambilight::parse_hex_rgb(hex).is_some()
        {
            st.led_color = hex.trim().to_ascii_uppercase();
            if !st.led_color.starts_with('#') {
                st.led_color = format!("#{}", st.led_color);
            }
        }
        let rgb_supported = st.led_rgb_supported;
        let led_on = st.led_on;
        let bri = st.led_brightness;
        let rgb = crate::ambilight::parse_hex_rgb(&st.led_color)
            .unwrap_or(gamakay_protocol::Rgb::new(0, 229, 255));
        let snapshot = st.clone();
        drop(st);

        if rgb_supported {
            let (r, g, b) = if led_on {
                let scale = u16::from(bri);
                (
                    ((u16::from(rgb.r) * scale) / 255) as u8,
                    ((u16::from(rgb.g) * scale) / 255) as u8,
                    ((u16::from(rgb.b) * scale) / 255) as u8,
                )
            } else {
                (0, 0, 0)
            };
            info!("Setting Logitech mouse RGB LED: on={led_on}, bri={bri}, rgb=({r},{g},{b})");
            if let Err(e) = host::set_keyboard_color(&self.route, r, g, b).await {
                warn!("Failed to apply Logitech mouse RGB LED via HID++: {:?}", e);
            }
        } else {
            debug!(
                "Logitech mouse '{}' has single firmware status LED (no HID++ 0x8070/0x8071 RGB); updated OmniDesk LED state: on={led_on}, bri={bri}",
                snapshot.name
            );
        }

        Ok(snapshot)
    }

    /// Dump programmable mouse buttons (HID++ `0x1B04`)
    pub async fn get_reprog_controls(&self) -> Vec<serde_json::Value> {
        match host::dump_reprog_controls(&self.route).await {
            Ok(controls) => controls
                .into_iter()
                .map(|c| serde_json::json!({ "debug": format!("{:?}", c) }))
                .collect(),
            Err(e) => {
                debug!("Failed to dump Logitech reprog controls: {:?}", e);
                Vec::new()
            }
        }
    }
}

pub type SharedLogitechController = Arc<RwLock<Option<Arc<LogitechController>>>>;

/// Background worker that queries connected Logitech mouse telemetry every 30s
/// and exposes it directly to Home Assistant MQTT and the local REST API.
pub fn spawn_logitech_worker(
    mqtt_cfg: crate::config::MqttConfig,
    via_device: Option<String>,
    configuration_url: Option<String>,
    shared_ctrl: SharedLogitechController,
) {
    tokio::spawn(async move {
        let route = match LogitechController::discover_best_route().await {
            Some(r) => r,
            None => DeviceRoute::Direct {
                vendor_id: 0x046d,
                product_id: 0xb023,
            },
        };
        let controller = Arc::new(LogitechController::new_with_route(route.clone()));
        *shared_ctrl.write().await = Some(Arc::clone(&controller));

        if !mqtt_cfg.enabled {
            loop {
                let _ = controller.refresh().await;
                tokio::time::sleep(std::time::Duration::from_secs(30)).await;
            }
        }

        // Query real device firmware entities via HID++ 0x0003
        let mut fw_ver = String::from("19.1.15");
        let mut fw_display = String::from("19.1.15 (MPM 19.01.B0015)");
        let mut fw_title = String::from("Logitech Mouse Firmware (MPM 19.01)");
        if let Ok(ents) = host::dump_firmware_entities(&route).await {
            for ent in &ents {
                if let openlogi_hid::FirmwareEntity::Readable { info, .. } = ent
                    && (info.active || info.prefix == "MPM")
                {
                    fw_ver = format!("{}.{}.{}", info.number, info.revision, info.build);
                    fw_display = format!(
                        "{}.{}.{} ({} {:02}.{:02}_B{:04})",
                        info.number,
                        info.revision,
                        info.build,
                        info.prefix,
                        info.number,
                        info.revision,
                        info.build
                    );
                    fw_title = format!(
                        "Logitech Firmware ({} {:02}.{:02})",
                        info.prefix, info.number, info.revision
                    );
                    break;
                }
            }
        }
        if let Ok(mut st) = controller.status.try_write() {
            st.firmware_version = fw_ver.clone();
        }

        let (mouse_name, mouse_id) = {
            let st = controller.status.read().await;
            let n = st.name.clone();
            let slug = n.to_lowercase().replace([' ', '-', '.'], "_");
            let clean_slug = slug.strip_prefix("logitech_").unwrap_or(&slug);
            (n, format!("logitech_{clean_slug}"))
        };

        let mut opts = rumqttc::MqttOptions::new(
            format!("{}-logitech", mqtt_cfg.client_id),
            &mqtt_cfg.host,
            mqtt_cfg.port,
        );
        opts.set_keep_alive(std::time::Duration::from_secs(30));
        let avail_topic = format!("{}/logitech/availability", mqtt_cfg.base_topic);
        opts.set_last_will(rumqttc::LastWill::new(
            avail_topic.clone(),
            "offline",
            rumqttc::QoS::AtLeastOnce,
            true,
        ));
        if let (Some(u), Some(p)) = (&mqtt_cfg.username, &mqtt_cfg.password) {
            opts.set_credentials(u, p);
        }

        let (client, mut eventloop) = rumqttc::AsyncClient::new(opts, 64);
        let base = format!("{}/logitech", mqtt_cfg.base_topic);
        let disc = mqtt_cfg.discovery_prefix.clone();

        let display_model = format!(
            "{} (HID++)",
            mouse_name.strip_prefix("Logitech ").unwrap_or(&mouse_name)
        );
        let mut mouse_map = serde_json::Map::new();
        mouse_map.insert("identifiers".to_string(), serde_json::json!([&mouse_id]));
        mouse_map.insert("name".to_string(), serde_json::json!(&mouse_name));
        mouse_map.insert("manufacturer".to_string(), serde_json::json!("Logitech"));
        mouse_map.insert("model".to_string(), serde_json::json!(display_model));
        mouse_map.insert("sw_version".to_string(), serde_json::json!(fw_display));
        if let Some(ref via) = via_device {
            mouse_map.insert("via_device".to_string(), serde_json::json!(via));
        }
        let cfg_url = configuration_url.unwrap_or_else(|| "https://support.logi.com".to_string());
        mouse_map.insert("configuration_url".to_string(), serde_json::json!(cfg_url));
        let mouse_dev = serde_json::json!(mouse_map);

        let ctrl_clone = Arc::clone(&controller);
        let client_clone = client.clone();
        let base_clone = base.clone();
        let disc_clone = disc.clone();
        let avail_clone = avail_topic.clone();
        let periph_avail_clone = format!("{}/peripherals/availability", mqtt_cfg.base_topic);
        let fw_ver_clone = fw_ver.clone();
        let fw_title_clone = fw_title.clone();
        let mouse_id_clone = mouse_id.clone();

        tokio::spawn(async move {
            loop {
                match eventloop.poll().await {
                    Ok(rumqttc::Event::Incoming(rumqttc::Incoming::ConnAck(_))) => {
                        info!("Connected Logitech MQTT client to broker; publishing discovery");
                        let _ = client_clone
                            .publish(&avail_clone, rumqttc::QoS::AtLeastOnce, true, "online")
                            .await;
                        let _ = client_clone
                            .publish(
                                &periph_avail_clone,
                                rumqttc::QoS::AtLeastOnce,
                                true,
                                "online",
                            )
                            .await;

                        // Clear any legacy redundant duplicate topics from HA registry
                        let old_duplicate_topics = [
                            format!(
                                "{disc_clone}/sensor/logitech_logitech_mx_master_3/battery/config"
                            ),
                            format!("{disc_clone}/number/logitech_logitech_mx_master_3/dpi/config"),
                            format!(
                                "{disc_clone}/number/logitech_logitech_mx_master_3/sensitivity/config"
                            ),
                            format!(
                                "{disc_clone}/select/logitech_logitech_mx_master_3/smartshift_mode/config"
                            ),
                            format!(
                                "{disc_clone}/switch/logitech_logitech_mx_master_3/smartshift/config"
                            ),
                            format!(
                                "{disc_clone}/update/logitech_logitech_mx_master_3/firmware/config"
                            ),
                            format!("{disc_clone}/light/logitech_logitech_mx_master_3/led/config"),
                        ];
                        for old_t in old_duplicate_topics {
                            let _ = client_clone
                                .publish(old_t, rumqttc::QoS::AtLeastOnce, true, "")
                                .await;
                        }

                        let configs = [
                            (
                                format!("{disc_clone}/sensor/{mouse_id_clone}/battery/config"),
                                serde_json::json!({
                                    "name": "Battery",
                                    "unique_id": format!("{mouse_id_clone}_battery"),
                                    "device_class": "battery",
                                    "unit_of_measurement": "%",
                                    "state_topic": format!("{base_clone}/battery/state"),
                                    "availability_topic": &avail_clone,
                                    "device": mouse_dev,
                                }),
                            ),
                            (
                                format!("{disc_clone}/number/{mouse_id_clone}/dpi/config"),
                                serde_json::json!({
                                    "name": "Sensor DPI",
                                    "unique_id": format!("{mouse_id_clone}_dpi"),
                                    "icon": "mdi:cursor-default-click-outline",
                                    "min": 200,
                                    "max": 4000,
                                    "step": 50,
                                    "mode": "slider",
                                    "state_topic": format!("{base_clone}/dpi/state"),
                                    "command_topic": format!("{base_clone}/dpi/set"),
                                    "availability_topic": &avail_clone,
                                    "device": mouse_dev,
                                }),
                            ),
                            (
                                format!("{disc_clone}/switch/{mouse_id_clone}/smartshift/config"),
                                serde_json::json!({
                                    "name": "SmartShift (Ratchet Mode)",
                                    "unique_id": format!("{mouse_id_clone}_smartshift"),
                                    "icon": "mdi:cog-clockwise",
                                    "state_topic": format!("{base_clone}/smartshift/state"),
                                    "command_topic": format!("{base_clone}/smartshift/set"),
                                    "payload_on": "ON",
                                    "payload_off": "OFF",
                                    "availability_topic": &periph_avail_clone,
                                    "device": mouse_dev,
                                }),
                            ),
                            (
                                format!(
                                    "{disc_clone}/select/{mouse_id_clone}/smartshift_mode/config"
                                ),
                                serde_json::json!({
                                    "name": "Scroll Wheel Mode",
                                    "unique_id": format!("{mouse_id_clone}_smartshift_mode"),
                                    "icon": "mdi:mouse-move-vertical",
                                    "options": ["Ratchet", "Free"],
                                    "state_topic": format!("{base_clone}/smartshift_mode/state"),
                                    "command_topic": format!("{base_clone}/smartshift_mode/set"),
                                    "availability_topic": &avail_clone,
                                    "device": mouse_dev,
                                }),
                            ),
                            (
                                format!("{disc_clone}/number/{mouse_id_clone}/sensitivity/config"),
                                serde_json::json!({
                                    "name": "SmartShift Sensitivity",
                                    "unique_id": format!("{mouse_id_clone}_sensitivity"),
                                    "icon": "mdi:speedometer-slow",
                                    "min": 1,
                                    "max": 50,
                                    "step": 1,
                                    "mode": "slider",
                                    "state_topic": format!("{base_clone}/sensitivity/state"),
                                    "command_topic": format!("{base_clone}/sensitivity/set"),
                                    "availability_topic": &avail_clone,
                                    "device": mouse_dev,
                                }),
                            ),
                            (
                                format!("{disc_clone}/update/{mouse_id_clone}/firmware/config"),
                                serde_json::json!({
                                    "name": "Firmware",
                                    "unique_id": format!("{mouse_id_clone}_firmware"),
                                    "state_topic": format!("{base_clone}/update/state"),
                                    "availability_topic": &avail_clone,
                                    "device": mouse_dev,
                                    "entity_category": "diagnostic",
                                    "device_class": "firmware",
                                }),
                            ),
                            (
                                format!("{disc_clone}/light/{mouse_id_clone}/led/config"),
                                serde_json::json!({
                                    "name": "Status LED",
                                    "unique_id": format!("{mouse_id_clone}_led"),
                                    "icon": "mdi:led-on",
                                    "schema": "json",
                                    "brightness": true,
                                    "state_topic": format!("{base_clone}/led/state"),
                                    "command_topic": format!("{base_clone}/led/set"),
                                    "availability_topic": &periph_avail_clone,
                                    "device": mouse_dev,
                                }),
                            ),
                        ];

                        for (topic, body) in configs {
                            let _ = client_clone
                                .publish(
                                    topic,
                                    rumqttc::QoS::AtLeastOnce,
                                    true,
                                    serde_json::to_vec(&body).unwrap_or_default(),
                                )
                                .await;
                        }

                        // Publish initial firmware update state
                        let update_json = serde_json::json!({
                            "installed_version": fw_ver_clone,
                            "latest_version": fw_ver_clone,
                            "title": fw_title_clone,
                            "release_url": "https://support.logi.com/hc/en-us/articles/360035037273",
                            "release_summary": "Official Logitech MX Master 3 firmware release.",
                            "in_progress": false,
                            "update_percentage": null
                        });
                        let _ = client_clone
                            .publish(
                                format!("{base_clone}/update/state"),
                                rumqttc::QoS::AtLeastOnce,
                                true,
                                update_json.to_string(),
                            )
                            .await;

                        // Publish initial LED state
                        let led_json = serde_json::json!({
                            "state": "ON",
                            "brightness": 255
                        });
                        let _ = client_clone
                            .publish(
                                format!("{base_clone}/led/state"),
                                rumqttc::QoS::AtLeastOnce,
                                true,
                                led_json.to_string(),
                            )
                            .await;

                        let _ = client_clone
                            .subscribe(format!("{base_clone}/dpi/set"), rumqttc::QoS::AtLeastOnce)
                            .await;
                        let _ = client_clone
                            .subscribe(
                                format!("{base_clone}/smartshift/set"),
                                rumqttc::QoS::AtLeastOnce,
                            )
                            .await;
                        let _ = client_clone
                            .subscribe(
                                format!("{base_clone}/smartshift_mode/set"),
                                rumqttc::QoS::AtLeastOnce,
                            )
                            .await;
                        let _ = client_clone
                            .subscribe(
                                format!("{base_clone}/sensitivity/set"),
                                rumqttc::QoS::AtLeastOnce,
                            )
                            .await;
                        let _ = client_clone
                            .subscribe(format!("{base_clone}/led/set"), rumqttc::QoS::AtLeastOnce)
                            .await;
                    }
                    Ok(rumqttc::Event::Incoming(rumqttc::Incoming::Publish(p))) => {
                        let topic = p.topic;
                        let payload = String::from_utf8_lossy(&p.payload).to_string();
                        if topic.ends_with("/dpi/set") {
                            if let Ok(val) = payload.parse::<u16>() {
                                let _ = ctrl_clone.set_dpi(val).await;
                                let _ = client_clone
                                    .publish(
                                        format!("{base_clone}/dpi/state"),
                                        rumqttc::QoS::AtLeastOnce,
                                        true,
                                        val.to_string(),
                                    )
                                    .await;
                            }
                        } else if topic.ends_with("/smartshift/set") {
                            let mode = if payload == "ON" { "Ratchet" } else { "Free" };
                            let _ = ctrl_clone.set_smartshift_mode(mode).await;
                            let _ = client_clone
                                .publish(
                                    format!("{base_clone}/smartshift/state"),
                                    rumqttc::QoS::AtLeastOnce,
                                    true,
                                    payload,
                                )
                                .await;
                            let _ = client_clone
                                .publish(
                                    format!("{base_clone}/smartshift_mode/state"),
                                    rumqttc::QoS::AtLeastOnce,
                                    true,
                                    mode,
                                )
                                .await;
                        } else if topic.ends_with("/smartshift_mode/set") {
                            let _ = ctrl_clone.set_smartshift_mode(&payload).await;
                            let _ = client_clone
                                .publish(
                                    format!("{base_clone}/smartshift_mode/state"),
                                    rumqttc::QoS::AtLeastOnce,
                                    true,
                                    payload.clone(),
                                )
                                .await;
                            let _ = client_clone
                                .publish(
                                    format!("{base_clone}/smartshift/state"),
                                    rumqttc::QoS::AtLeastOnce,
                                    true,
                                    if payload == "Ratchet" { "ON" } else { "OFF" },
                                )
                                .await;
                        } else if topic.ends_with("/sensitivity/set") {
                            if let Ok(val) = payload.parse::<u8>() {
                                let _ = ctrl_clone.set_smartshift_sensitivity(val).await;
                                let _ = client_clone
                                    .publish(
                                        format!("{base_clone}/sensitivity/state"),
                                        rumqttc::QoS::AtLeastOnce,
                                        true,
                                        val.to_string(),
                                    )
                                    .await;
                            }
                        } else if topic.ends_with("/led/set") {
                            let mut on = true;
                            let mut bri = 255u8;
                            if let Ok(val) = serde_json::from_str::<serde_json::Value>(&payload) {
                                if let Some(s) = val.get("state").and_then(|x| x.as_str()) {
                                    on = s == "ON";
                                }
                                if let Some(b) = val.get("brightness").and_then(|x| x.as_u64()) {
                                    bri = b.min(255) as u8;
                                }
                            } else {
                                on = payload == "ON" || payload == "true";
                            }
                            let _ = ctrl_clone.set_led(Some(on), Some(bri), None).await;
                            let echo = serde_json::json!({
                                "state": if on { "ON" } else { "OFF" },
                                "brightness": bri
                            });
                            let _ = client_clone
                                .publish(
                                    format!("{base_clone}/led/state"),
                                    rumqttc::QoS::AtLeastOnce,
                                    true,
                                    echo.to_string(),
                                )
                                .await;
                        }
                    }
                    Ok(_) => {}
                    Err(_) => {
                        tokio::time::sleep(std::time::Duration::from_secs(3)).await;
                    }
                }
            }
        });

        // 30s Polling Loop
        loop {
            if let Ok(st) = controller.refresh().await {
                let _ = client
                    .publish(
                        format!("{base}/battery/state"),
                        rumqttc::QoS::AtLeastOnce,
                        true,
                        st.battery_pct.to_string(),
                    )
                    .await;
                if let Some(dpi) = st.current_dpi {
                    let _ = client
                        .publish(
                            format!("{base}/dpi/state"),
                            rumqttc::QoS::AtLeastOnce,
                            true,
                            dpi.to_string(),
                        )
                        .await;
                }
                let _ = client
                    .publish(
                        format!("{base}/smartshift/state"),
                        rumqttc::QoS::AtLeastOnce,
                        true,
                        if st.smartshift_active { "ON" } else { "OFF" },
                    )
                    .await;
                let _ = client
                    .publish(
                        format!("{base}/smartshift_mode/state"),
                        rumqttc::QoS::AtLeastOnce,
                        true,
                        st.smartshift_mode,
                    )
                    .await;
                let _ = client
                    .publish(
                        format!("{base}/sensitivity/state"),
                        rumqttc::QoS::AtLeastOnce,
                        true,
                        st.smartshift_sensitivity.to_string(),
                    )
                    .await;
                let led_json = serde_json::json!({
                    "state": if st.led_on { "ON" } else { "OFF" },
                    "brightness": st.led_brightness
                });
                let _ = client
                    .publish(
                        format!("{base}/led/state"),
                        rumqttc::QoS::AtLeastOnce,
                        true,
                        led_json.to_string(),
                    )
                    .await;
            }
            tokio::time::sleep(std::time::Duration::from_secs(30)).await;
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn test_mouse_probe() {
        if let Some(route) = LogitechController::discover_best_route().await {
            println!("Discovered route: {:?}", route);
            if let Ok(ents) = host::dump_firmware_entities(&route).await {
                println!("Firmware entities: {:#?}", ents);
            }
            if let Ok(feats) = host::dump_features(&route).await {
                println!("Features: {:#?}", feats);
            }
        } else {
            println!("No Logitech route found");
        }
    }
}
