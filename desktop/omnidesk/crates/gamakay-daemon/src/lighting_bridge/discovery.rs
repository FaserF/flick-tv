use super::*;

pub fn spawn_peripheral_discovery_worker(state: Arc<RwLock<SharedLightingState>>) {
    thread::Builder::new()
        .name("omnidesk-peripheral-discovery".into())
        .spawn(move || {
            loop {
                let mut keyboards = Vec::new();
                let mut seen_vid_pid = std::collections::HashSet::new();

                // 1. Include active primary RY5088/Akko device from SharedLightingState if present
                if let Ok(g) = state.read()
                    && let Some(ref id) = g.last_identity
                {
                    let model = DeviceRegistry::resolve(id.vid, id.pid, id.dev_id);
                    let caps = model.capabilities();
                    seen_vid_pid.insert((id.vid, id.pid));
                    keyboards.push(ConnectedKeyboardInfo {
                        id: format!("{:04x}_{:04x}", id.vid, id.pid),
                        model_name: id.model_name.clone(),
                        vid: id.vid,
                        pid: id.pid,
                        dev_id: id.dev_id,
                        firmware_version: format!("0x{:04X}", id.usb_version),
                        connection_mode: format!("{:?}", id.connection_mode),
                        online: id.is_online,
                        battery_pct: Some(id.battery_pct),
                        has_rgb: true,
                        has_screen: caps.has_screen,
                        has_hall_effect: caps.has_hall_effect,
                        has_side_led: caps.has_side_led,
                        has_rotary_knob: caps.has_rotary_knob,
                        layout: "ISO-DE",
                    });
                }

                // 2. Enumerate any additional 0x3151 (GamaKay / Akko) interfaces
                if let Ok(ifaces) = HidTransport::enumerate_hid_interfaces() {
                    for iface in ifaces {
                        if iface.vid == 0x3151
                            && iface.usage_page == 0xFFFF
                            && iface.usage == 0x0002
                            && seen_vid_pid.insert((iface.vid, iface.pid))
                        {
                            let model = DeviceRegistry::resolve(iface.vid, iface.pid, 0);
                            let caps = model.capabilities();
                            let mode = if iface.pid == 0x4011 {
                                "Dongle24G"
                            } else {
                                "Usb"
                            };
                            keyboards.push(ConnectedKeyboardInfo {
                                id: format!("{:04x}_{:04x}", iface.vid, iface.pid),
                                model_name: iface
                                    .product
                                    .clone()
                                    .unwrap_or_else(|| caps.display_name.to_string()),
                                vid: iface.vid,
                                pid: iface.pid,
                                dev_id: 0,
                                firmware_version: format!("0x{:04X}", iface.release_number),
                                connection_mode: mode.to_string(),
                                online: true,
                                battery_pct: None,
                                has_rgb: true,
                                has_screen: caps.has_screen,
                                has_hall_effect: caps.has_hall_effect,
                                has_side_led: caps.has_side_led,
                                has_rotary_knob: caps.has_rotary_knob,
                                layout: "ISO-DE",
                            });
                        }
                    }
                }

                // 3. Detect CM Storm QuickFire Rapid-i (0x2516:0x0020)
                if let Ok(rapid) = CoolerMasterRapidI::open() {
                    let id = rapid.identity();
                    if seen_vid_pid.insert((id.vid, id.pid)) {
                        let caps = DeviceRegistry::resolve(id.vid, id.pid, 0).capabilities();
                        keyboards.push(ConnectedKeyboardInfo {
                            id: String::from("cm_storm_rapid_i"),
                            model_name: id.product_string.clone(),
                            vid: id.vid,
                            pid: id.pid,
                            dev_id: 0,
                            firmware_version: id.firmware_version.clone(),
                            connection_mode: String::from("Usb"),
                            online: id.is_online,
                            battery_pct: None,
                            has_rgb: false,
                            has_screen: caps.has_screen,
                            has_hall_effect: caps.has_hall_effect,
                            has_side_led: caps.has_side_led,
                            has_rotary_knob: caps.has_rotary_knob,
                            layout: "ISO-DE",
                        });
                    }
                }

                // 4. Detect Bluetooth LE keyboards (e.g. 5075BP-EU-1 / Akko 5075)
                if let Ok(ble_list) = crate::ble_probe::probe_paired_gamakay_ble() {
                    for ble in ble_list {
                        if ble.is_connected && seen_vid_pid.insert((0x3151, 0x4013)) {
                            keyboards.push(ConnectedKeyboardInfo {
                                id: String::from("akko_5075_ble"),
                                model_name: ble.name.clone(),
                                vid: 0x3151,
                                pid: 0x4013,
                                dev_id: 0,
                                firmware_version: String::from("BLE 5.0 (0x0103)"),
                                connection_mode: String::from("BluetoothLe"),
                                online: true,
                                battery_pct: ble.battery_pct,
                                has_rgb: true,
                                has_screen: false,
                                has_hall_effect: false,
                                has_side_led: true,
                                has_rotary_knob: true,
                                layout: "ISO-DE",
                            });
                        }
                    }
                }

                if let Ok(mut g) = state.write() {
                    g.connected_keyboards = keyboards;
                }

                thread::sleep(Duration::from_secs(3));
            }
        })
        .expect("Failed to spawn peripheral discovery worker");
}

/// Lift keyboard Ambilight brightness & vividness so keycaps glow clearly even in dark scenes.
pub(super) fn boost_keyboard_ambilight(c: Rgb) -> Rgb {
    if c.r.max(c.g).max(c.b) <= 3 {
        return Rgb::BLACK;
    }
    let lift = |v: u8| -> f32 { (f32::from(v) / 255.0).powf(0.55) * 255.0 };
    let r = lift(c.r);
    let g = lift(c.g);
    let b = lift(c.b);
    let luma = 0.299 * r + 0.587 * g + 0.114 * b;
    let sat = 1.35_f32;
    Rgb::new(
        (luma + (r - luma) * sat).clamp(0.0, 255.0).round() as u8,
        (luma + (g - luma) * sat).clamp(0.0, 255.0).round() as u8,
        (luma + (b - luma) * sat).clamp(0.0, 255.0).round() as u8,
    )
}

pub fn now_rtc_timestamp() -> RtcTimestamp {
    RtcTimestamp::now_local()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_ipc_multi_and_range_updates() {
        let cfg = DaemonConfig::default();
        let mut st = SharedLightingState::new(&cfg);
        assert!(st.win11_autonomous);

        // Take ownership
        apply_lamp_array_ipc_packet(&mut st, &[IPC_MSG_AUTONOMOUS, 0]);
        assert!(!st.win11_autonomous);
        assert_eq!(st.effective_owner(), LightingOwnerMode::Win11LampArray);

        // Range update lamps 0..=4 to cyan at 100% intensity
        apply_lamp_array_ipc_packet(
            &mut st,
            &[IPC_MSG_RANGE_UPDATE, 0, 0, 4, 0, 0, 200, 255, 255],
        );
        assert_eq!(st.win11_lamps[0], Rgb::new(0, 200, 255));
        assert_eq!(st.win11_lamps[4], Rgb::new(0, 200, 255));
        assert_eq!(st.win11_lamps[5], Rgb::BLACK);

        // Multi update lamp 82 (side lightbar)
        apply_lamp_array_ipc_packet(&mut st, &[IPC_MSG_MULTI_UPDATE, 1, 82, 0, 255, 50, 0, 255]);
        assert_eq!(st.win11_lamps[82], Rgb::new(255, 50, 0));
    }
}
