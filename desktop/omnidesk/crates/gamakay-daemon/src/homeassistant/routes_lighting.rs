use super::*;

pub(super) async fn handle_set_main_light(
    State(ctx): State<ApiContext>,
    Json(req): Json<HardwareLightRequest>,
) -> impl IntoResponse {
    let mut cfg = ctx.state.read().expect("state lock").main_light;
    if req.on == Some(false) {
        cfg.effect = MainLightEffect::Off;
        if let Ok(mut g) = ctx.state.write() {
            g.requested_mode = LightingOwnerMode::Hardware;
            g.main_light = cfg;
        }
        let _ = ctx.cmd_tx.send(HardwareCommand::SetMainLight(cfg));
        return (StatusCode::OK, Json(json!({"ok": true, "main_light": cfg})));
    }

    if let Some(ref ef) = req.effect
        && let Some(host_mode) = LightingOwnerMode::from_name(ef)
        && host_mode != LightingOwnerMode::Hardware
    {
        if let Ok(mut g) = ctx.state.write() {
            g.requested_mode = host_mode;
        }
        return (
            StatusCode::OK,
            Json(json!({"ok": true, "lighting_owner": host_mode.as_str(), "main_light": cfg})),
        );
    }

    if cfg.effect == MainLightEffect::Off {
        cfg.effect = MainLightEffect::AlwaysOn;
    }
    let is_rainbow = req.dazzle.or(req.rainbow).unwrap_or(false)
        || req
            .effect
            .as_deref()
            .map(|e| e.to_ascii_lowercase())
            .map(|e| e == "dazzling" || e == "rainbow")
            .unwrap_or(false);
    if let Some(ref color_val) = req.color {
        let parsed = match color_val {
            serde_json::Value::Array(arr) if arr.len() >= 3 => {
                let r = arr[0].as_u64().unwrap_or(0) as u8;
                let g = arr[1].as_u64().unwrap_or(0) as u8;
                let b = arr[2].as_u64().unwrap_or(0) as u8;
                Some(Rgb::new(r, g, b))
            }
            serde_json::Value::Object(map) => {
                let r = map.get("r").and_then(|v| v.as_u64()).unwrap_or(0) as u8;
                let g = map.get("g").and_then(|v| v.as_u64()).unwrap_or(0) as u8;
                let b = map.get("b").and_then(|v| v.as_u64()).unwrap_or(0) as u8;
                Some(Rgb::new(r, g, b))
            }
            _ => None,
        };
        if let Some(c) = parsed {
            cfg.color = c;
            cfg.dazzle = is_rainbow;
        }
    } else if is_rainbow {
        cfg.dazzle = true;
    } else if let Some(d) = req.dazzle.or(req.rainbow) {
        cfg.dazzle = d;
    }
    if let Some(sp) = req.speed {
        cfg.speed = sp.min(4);
    }
    if let Some(br) = req.brightness {
        cfg.brightness = if br <= 4 {
            br
        } else {
            ((u16::from(br) * 4 + 127) / 255) as u8
        };
    }
    if let Some(ref ef) = req.effect
        && let Some(parsed) = MainLightEffect::from_name(ef)
    {
        cfg.effect = parsed;
    }
    if cfg.effect != MainLightEffect::ScreenColor {
        if let Ok(mut g) = ctx.state.write() {
            g.requested_mode = LightingOwnerMode::Hardware;
            g.main_light = cfg;
        }
    } else if let Ok(mut g) = ctx.state.write() {
        g.main_light = cfg;
    }
    let _ = ctx.cmd_tx.send(HardwareCommand::SetMainLight(cfg));
    (StatusCode::OK, Json(json!({"ok": true, "main_light": cfg})))
}

pub(super) async fn handle_set_side_light(
    State(ctx): State<ApiContext>,
    Json(req): Json<HardwareLightRequest>,
) -> impl IntoResponse {
    let mut cfg = ctx.state.read().expect("state lock").side_light;
    if req.on == Some(false) {
        cfg.effect = SideLightEffect::Off;
    } else {
        if cfg.effect == SideLightEffect::Off {
            cfg.effect = SideLightEffect::AlwaysOn;
        }
        let is_rainbow = req.dazzle.or(req.rainbow).unwrap_or(false)
            || req
                .effect
                .as_deref()
                .map(|e| e.to_ascii_lowercase())
                .map(|e| e == "dazzling" || e == "rainbow" || e == "wave")
                .unwrap_or(false);
        if let Some(ref color_val) = req.color {
            let parsed = match color_val {
                serde_json::Value::Array(arr) if arr.len() >= 3 => {
                    let r = arr[0].as_u64().unwrap_or(0) as u8;
                    let g = arr[1].as_u64().unwrap_or(0) as u8;
                    let b = arr[2].as_u64().unwrap_or(0) as u8;
                    Some(Rgb::new(r, g, b))
                }
                serde_json::Value::Object(map) => {
                    let r = map.get("r").and_then(|v| v.as_u64()).unwrap_or(0) as u8;
                    let g = map.get("g").and_then(|v| v.as_u64()).unwrap_or(0) as u8;
                    let b = map.get("b").and_then(|v| v.as_u64()).unwrap_or(0) as u8;
                    Some(Rgb::new(r, g, b))
                }
                _ => None,
            };
            if let Some(c) = parsed {
                cfg.color = c;
                cfg.dazzle = is_rainbow;
            }
        } else if is_rainbow {
            cfg.dazzle = true;
        } else if let Some(d) = req.dazzle.or(req.rainbow) {
            cfg.dazzle = d;
        }
        if let Some(sp) = req.speed {
            cfg.speed = sp.min(4);
        }
        if let Some(br) = req.brightness {
            cfg.brightness = if br <= 4 {
                br
            } else {
                ((u16::from(br) * 4 + 127) / 255) as u8
            };
        }
        if let Some(ref ef) = req.effect
            && let Some(parsed) = SideLightEffect::from_name(ef)
        {
            cfg.effect = parsed;
        }
    }
    if let Ok(mut g) = ctx.state.write() {
        g.side_light = cfg;
    }
    let _ = ctx.cmd_tx.send(HardwareCommand::SetSideLight(cfg));
    (StatusCode::OK, Json(json!({"ok": true, "side_light": cfg})))
}

pub(super) async fn handle_set_source(
    State(ctx): State<ApiContext>,
    Json(req): Json<SetSourceRequest>,
) -> impl IntoResponse {
    let mode = if req.mode.eq_ignore_ascii_case("toggle") {
        let cur = ctx
            .state
            .read()
            .map(|g| g.requested_mode)
            .unwrap_or(LightingOwnerMode::ScreenAmbilight);
        if cur == LightingOwnerMode::Hardware {
            LightingOwnerMode::ScreenAmbilight
        } else {
            LightingOwnerMode::Hardware
        }
    } else {
        let Some(m) = LightingOwnerMode::from_name(&req.mode) else {
            return (
                StatusCode::BAD_REQUEST,
                Json(json!({"error": format!("Unknown lighting mode '{}'", req.mode)})),
            );
        };
        m
    };
    if let Ok(mut g) = ctx.state.write() {
        g.requested_mode = mode;
    }
    if mode == LightingOwnerMode::ScreenAmbilight
        && let Ok(mut s) = ctx.ambilight_state.write()
    {
        s.power = true;
        s.mode = crate::ambilight::AmbilightMode::ScreenMirror;
    }
    (
        StatusCode::OK,
        Json(json!({"ok": true, "mode": mode.as_str()})),
    )
}

pub(super) async fn handle_set_overlay(
    State(ctx): State<ApiContext>,
    Json(req): Json<OverlayRequest>,
) -> impl IntoResponse {
    let Ok(color) = Rgb::from_hex(&req.color) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"error": "Invalid hex color"})),
        );
    };
    let effect = match req.effect.trim().to_ascii_lowercase().as_str() {
        "blink" => HaOverlayEffect::Blink,
        "pulse" => HaOverlayEffect::Pulse,
        "clear" | "off" => HaOverlayEffect::Clear,
        _ => HaOverlayEffect::Solid,
    };

    let key_names = req.keys.unwrap_or_else(|| {
        vec![
            "Escape".into(),
            "F1".into(),
            "F2".into(),
            "F3".into(),
            "F4".into(),
        ]
    });
    let mut slots = Vec::new();
    for name in &key_names {
        if let Some(k) = find_key_by_id(name) {
            slots.push(k.matrix_slot);
        } else if let Ok(raw_slot) = name.parse::<u8>() {
            slots.push(raw_slot);
        }
    }

    let overlay = HaZoneOverlay::from_slots(
        req.overlay_id.unwrap_or(0),
        effect,
        color,
        req.ttl_sec.unwrap_or(0),
        &slots,
    );
    if let Ok(mut g) = ctx.state.write() {
        g.upsert_overlay(overlay);
    }
    (StatusCode::OK, Json(json!({"ok": true, "slots": slots})))
}

pub(super) async fn handle_set_profile(
    State(ctx): State<ApiContext>,
    Json(req): Json<ProfileRequest>,
) -> impl IntoResponse {
    if !(1..=4).contains(&req.profile) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"error": "Profile must be 1..=4"})),
        );
    }
    let _ = ctx
        .cmd_tx
        .send(HardwareCommand::SetProfile(req.profile - 1));
    (
        StatusCode::OK,
        Json(json!({"ok": true, "profile": req.profile})),
    )
}

pub(super) async fn handle_set_polling(
    State(ctx): State<ApiContext>,
    Json(req): Json<PollingRequest>,
) -> impl IntoResponse {
    let Some(rate) = PollingRate::from_hz(req.hz) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({"error": "Unsupported polling rate"})),
        );
    };
    let _ = ctx.cmd_tx.send(HardwareCommand::SetPollingRate(rate));
    (
        StatusCode::OK,
        Json(json!({"ok": true, "hz": rate.as_hz()})),
    )
}

pub(super) async fn handle_screen_card(
    State(ctx): State<ApiContext>,
    Json(req): Json<ScreenCardRequest>,
) -> impl IntoResponse {
    let accent_color = Rgb::from_hex(&req.accent).unwrap_or(Rgb::new(0, 190, 255));
    let card = ScreenCard {
        title: req.title.clone(),
        value: req.value.clone(),
        subtitle: req.subtitle,
        footer: req.footer,
        accent_color,
        ..ScreenCard::default()
    };
    if let Ok(mut g) = ctx.state.write() {
        g.last_screen_message = format!("{}: {}", req.title, req.value);
    }

    let orientation = req
        .orientation
        .as_deref()
        .map(ScreenOrientation::from_name)
        .unwrap_or(ScreenOrientation::Normal);

    let frame = card.render_rgb565_oriented(orientation);
    let mut uploaded = false;
    if let Some(slot) = req.upload_slot
        && slot <= 4
        && req.confirm_flash_write
    {
        let _ = ctx.cmd_tx.send(HardwareCommand::UploadScreenCard {
            card,
            slot,
            orientation,
        });
        uploaded = true;
    }
    (
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "rgb565_bytes": frame.len(),
            "uploaded_to_flash": uploaded,
            "orientation": orientation.as_str(),
        })),
    )
}

pub(super) async fn handle_screen_reset_clock(State(ctx): State<ApiContext>) -> impl IntoResponse {
    if let Ok(mut g) = ctx.state.write() {
        g.auto_live_tft_theme = None;
    }
    let _ = ctx.cmd_tx.send(HardwareCommand::ResetScreenToClock);
    (
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "message": "Screen reset to native real-time clock and status display",
        })),
    )
}

