use super::*;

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
                        include!("worker_connack.rs");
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

