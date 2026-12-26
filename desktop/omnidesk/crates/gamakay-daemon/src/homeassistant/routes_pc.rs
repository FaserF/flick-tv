use super::*;

pub(super) async fn handle_pc_action(Json(req): Json<PcActionRequest>) -> impl IntoResponse {
    let ok = match req.action.trim().to_ascii_lowercase().as_str() {
        "lock" => crate::windows_pc::lock_workstation(),
        "sleep" => crate::windows_pc::sleep_system(),
        "restart" => crate::windows_pc::restart_system(),
        "shutdown" => crate::windows_pc::shutdown_system(),
        "screen_off" => {
            crate::windows_pc::set_monitor_power(false);
            true
        }
        "volume_up" | "volume_down" | "media_play_pause" => {
            #[cfg(target_os = "windows")]
            unsafe {
                use windows::Win32::UI::Input::KeyboardAndMouse::{
                    KEYEVENTF_KEYUP, VK_MEDIA_PLAY_PAUSE, VK_VOLUME_DOWN, VK_VOLUME_UP, keybd_event,
                };
                let vk = match req.action.trim().to_ascii_lowercase().as_str() {
                    "volume_up" => VK_VOLUME_UP.0 as u8,
                    "volume_down" => VK_VOLUME_DOWN.0 as u8,
                    _ => VK_MEDIA_PLAY_PAUSE.0 as u8,
                };
                keybd_event(vk, 0, Default::default(), 0);
                keybd_event(vk, 0, KEYEVENTF_KEYUP, 0);
            }
            true
        }
        _ => false,
    };
    (
        StatusCode::OK,
        Json(json!({"ok": ok, "action": req.action})),
    )
}

pub(super) async fn handle_screen_sync_clock(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let fmt = ctx
        .state
        .read()
        .expect("state lock")
        .tft_date_format
        .clone();
    let mut ts = crate::lighting_bridge::now_rtc_timestamp();
    ts.date_format = match fmt.as_str() {
        "DD.MM.YYYY" => 1,
        "YYYY-MM-DD" => 2,
        "MM/DD/YYYY" => 3,
        _ => 0,
    };
    let _ = ctx.cmd_tx.send(HardwareCommand::SyncClock(ts));
    (
        StatusCode::OK,
        Json(json!({"ok": true, "message": "Systemuhr synchronisiert"})),
    )
}

pub(super) async fn handle_screen_date_format(
    State(ctx): State<ApiContext>,
    Json(req): Json<DateFormatRequest>,
) -> impl IntoResponse {
    if let Ok(mut g) = ctx.state.write() {
        g.tft_date_format = req.format.clone();
    }
    let mut ts = crate::lighting_bridge::now_rtc_timestamp();
    ts.date_format = match req.format.as_str() {
        "DD.MM.YYYY" => 1,
        "YYYY-MM-DD" => 2,
        "MM/DD/YYYY" => 3,
        _ => 0,
    };
    let _ = ctx.cmd_tx.send(HardwareCommand::SyncClock(ts));
    (
        StatusCode::OK,
        Json(json!({"ok": true, "format": req.format})),
    )
}

pub(super) async fn handle_get_he_config(
    State(ctx): State<ApiContext>,
    axum::extract::Query(query): axum::extract::Query<GetHeConfigRequest>,
) -> impl IntoResponse {
    let slot = query.slot.unwrap_or(14); // Default to WASD/W
    let st = ctx.state.read().expect("state lock");
    if let Some(cfg) = st.magnetism_configs.iter().find(|c| c.matrix_slot == slot) {
        return (
            StatusCode::OK,
            Json(json!({
                "matrixSlot": cfg.matrix_slot,
                "mode": format!("{:?}", cfg.mode),
                "rapidTrigger": cfg.rapid_trigger,
                "actuationMm": cfg.actuation_mm,
                "releaseMm": cfg.release_mm,
                "rtPressMm": cfg.rt_press_mm,
                "rtLiftMm": cfg.rt_lift_mm,
                "topDeadzoneMm": cfg.top_deadzone_mm,
                "bottomDeadzoneMm": cfg.bottom_deadzone_mm,
            })),
        );
    }
    (
        StatusCode::OK,
        Json(json!({
            "matrixSlot": slot,
            "mode": "Normal",
            "rapidTrigger": false,
            "actuationMm": 2.0,
            "releaseMm": 2.0,
            "rtPressMm": 0.3,
            "rtLiftMm": 0.3,
            "topDeadzoneMm": 0.0,
            "bottomDeadzoneMm": 0.3,
        })),
    )
}

pub(super) async fn handle_set_he_config(
    State(ctx): State<ApiContext>,
    Json(req): Json<SetHeConfigRequest>,
) -> impl IntoResponse {
    let slot = req.cfg.matrix_slot.unwrap_or(0) as u8;
    let config = KeyMagnetismConfig {
        matrix_slot: slot,
        key_id: String::new(),
        switch_type: gamakay_protocol::SwitchType::OutemuDefault,
        mode: KeyMagnetismMode::Normal,
        rapid_trigger: req.cfg.rapid_trigger,
        actuation_mm: req.cfg.actuation_mm,
        release_mm: req.cfg.release_mm,
        rt_press_mm: req.cfg.rt_press_mm,
        rt_lift_mm: req.cfg.rt_lift_mm,
        bottom_deadzone_mm: req.cfg.bottom_deadzone_mm,
        top_deadzone_mm: req.cfg.top_deadzone_mm,
        dks_travel_mm: 0.0,
        dks_triggers: [0; 4],
        mt_time_ms: 0,
        snap_partner_slot: None,
    };
    if req.apply_all {
        let _ = ctx.cmd_tx.send(HardwareCommand::SetAllKeyMagnetism(config));
        (
            StatusCode::OK,
            Json(
                json!({"ok": true, "message": "Hall-Effect Einstellungen auf alle 82 Tasten angewendet."}),
            ),
        )
    } else {
        let _ = ctx
            .cmd_tx
            .send(HardwareCommand::SetSingleKeyMagnetism(config));
        (
            StatusCode::OK,
            Json(
                json!({"ok": true, "message": format!("Hall-Effect Einstellungen auf Taste Slot {} angewendet.", slot)}),
            ),
        )
    }
}

pub(super) async fn handle_bind_key(
    State(ctx): State<ApiContext>,
    Json(req): Json<BindKeyRequest>,
) -> impl IntoResponse {
    let assignment = if req.kind == "ha_trigger" {
        KeyAssignment::SmartHomeTrigger {
            action_id: req.code.clamp(1, 32),
        }
    } else {
        KeyAssignment::StandardKey {
            modifiers: 0,
            key: req.code,
            key2: 0,
        }
    };
    let _ = ctx.cmd_tx.send(HardwareCommand::BindKeyAction {
        profile: req.profile,
        fn_layer: req.fn_layer,
        matrix_slot: req.matrix_slot,
        assignment,
    });
    (
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "message": format!("Taste auf Slot {} erfolgreich belegt.", req.matrix_slot)
        })),
    )
}

pub(super) async fn handle_firmware_inspect(Json(req): Json<FirmwareInspectRequest>) -> impl IntoResponse {
    let Ok(bytes) = std::fs::read(&req.path) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"error": format!("Datei nicht gefunden: {}", req.path)})),
        );
    };
    let Ok((fmt, raw)) = ry_firmware_tools::load_any_firmware_bytes(&bytes) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"error": "Firmware Container konnte nicht geladen werden"})),
        );
    };
    let Ok(rep) = ry_firmware_tools::inspect_firmware(fmt, &raw) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"error": "Firmware-Analyse fehlgeschlagen"})),
        );
    };
    (
        StatusCode::OK,
        Json(json!({
            "sourceFormat": format!("{:?}", rep.source_format),
            "rawSizeBytes": rep.raw_size_bytes,
            "appPartitionBytes": rep.app_partition_bytes,
            "appMagicTag": rep.safety.app_magic_tag.clone(),
            "appMagicValid": rep.safety.app_magic_valid,
            "appVectorsValid": rep.safety.app_vectors_valid,
            "bootloaderUsb": rep.bootloader_usb_vid_pid.unwrap_or_default(),
            "appUsb": rep.app_usb_vid_pid.unwrap_or_default(),
            "appBcd": rep.app_usb_bcd_version.unwrap_or_default(),
            "safetyPass": rep.safety.bootloader_safe_extractable,
        })),
    )
}

#[derive(Debug, Deserialize)]
pub struct AmbilightNotifyRequest {
    pub r: Option<u8>,
    pub g: Option<u8>,
    pub b: Option<u8>,
    pub duration_ms: Option<u64>,
    pub top_only: Option<bool>,
}

pub(super) async fn handle_ambilight_notify(
    State(ctx): State<ApiContext>,
    Json(req): Json<AmbilightNotifyRequest>,
) -> impl IntoResponse {
    let color = Rgb::new(
        req.r.unwrap_or(0),
        req.g.unwrap_or(180),
        req.b.unwrap_or(255),
    );
    let dur = Duration::from_millis(req.duration_ms.unwrap_or(2000).clamp(200, 15_000));
    let top_only = req.top_only.unwrap_or(true);
    if let Ok(mut s) = ctx.ambilight_state.write() {
        s.trigger_notify(color, dur, top_only);
    }
    (
        StatusCode::OK,
        Json(
            json!({"ok": true, "r": color.r, "g": color.g, "b": color.b, "duration_ms": dur.as_millis()}),
        ),
    )
}

#[derive(Debug, Deserialize)]
pub struct CaseLightRequest {
    pub power: Option<bool>,
    pub r: Option<u8>,
    pub g: Option<u8>,
    pub b: Option<u8>,
}

pub(super) async fn handle_set_case_light(
    State(ctx): State<ApiContext>,
    Json(req): Json<CaseLightRequest>,
) -> impl IntoResponse {
    let (on, r, g, b) = {
        let mut s = ctx.ambilight_state.write().expect("ambilight lock");
        let on = req.power.unwrap_or(!s.case_power);
        s.case_power = on;
        let r = req.r.unwrap_or(s.case_color.r);
        let g = req.g.unwrap_or(s.case_color.g);
        let b = req.b.unwrap_or(s.case_color.b);
        if req.r.is_some() || req.g.is_some() || req.b.is_some() {
            s.case_sync = false;
            s.case_color = Rgb::new(r, g, b);
        }
        (on, r, g, b)
    };
    crate::windows_pc::set_case_lighting(r, g, b, on);
    (
        StatusCode::OK,
        Json(json!({"ok": true, "power": on, "r": r, "g": g, "b": b})),
    )
}

pub(super) async fn handle_toggle_all_lights(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let ambi_p = {
        let mut s = ctx.ambilight_state.write().expect("ambilight lock");
        let next = !s.power;
        s.power = next;
        s.desk_glow = next;
        s.case_power = next;
        next
    };

    {
        let mut st = ctx.state.write().expect("state lock");
        if ambi_p {
            st.requested_mode = LightingOwnerMode::ScreenAmbilight;
        } else {
            st.requested_mode = LightingOwnerMode::Hardware;
        }
    }

    crate::windows_pc::set_case_lighting(0, 180, 255, ambi_p);

    (
        StatusCode::OK,
        Json(json!({"ok": true, "all_lights_on": ambi_p})),
    )
}

