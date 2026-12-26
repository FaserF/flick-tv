{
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
