use super::*;

pub fn build_live_card(theme: &str) -> ScreenCard {
    let m = crate::windows_pc::gather_host_metrics();
    let ts = crate::lighting_bridge::now_rtc_timestamp();

    match theme {
        "ha" => ScreenCard {
            title: "HOME ASSISTANT".to_string(),
            value: "SMART HOME".to_string(),
            subtitle: "Desktop • Online".to_string(),
            footer: format!(
                "{:02}.{:02}.{:04} • {:02}:{:02}",
                ts.day, ts.month, ts.year, ts.hour, ts.minute
            ),
            accent_color: Rgb::new(16, 185, 129),
            ..ScreenCard::default()
        },
        "clock" => ScreenCard {
            title: "SYSTEM ZEIT".to_string(),
            value: format!("{:02}:{:02}", ts.hour, ts.minute),
            subtitle: format!("{:02}.{:02}.{:04}", ts.day, ts.month, ts.year),
            footer: format!(
                "{:.0}% CPU • {:.0}°C",
                m.cpu_usage_pct,
                m.gpu_temp_c.unwrap_or(45.0)
            ),
            accent_color: Rgb::new(14, 165, 233),
            ..ScreenCard::default()
        },
        _ => ScreenCard {
            title: "FABIAN-PC • RTX 3060".to_string(),
            value: format!(
                "{:.0}% • {:.0}°C",
                m.cpu_usage_pct,
                m.gpu_temp_c.unwrap_or(45.0)
            ),
            subtitle: format!(
                "RAM {:.1}/{:.1} GB",
                m.ram_total_gb - m.ram_free_gb,
                m.ram_total_gb
            ),
            footer: format!(
                "SSD {:.0} GB • {:02}:{:02}",
                m.disk_free_gb, ts.hour, ts.minute
            ),
            accent_color: Rgb::new(0, 190, 255),
            ..ScreenCard::default()
        },
    }
}

pub fn spawn_live_tft_worker(ctx: ApiContext) {
    tokio::spawn(async move {
        tokio::time::sleep(Duration::from_secs(4)).await;
        let mut last_rendered: Option<(String, String, String, String)> = None;
        loop {
            let (theme_opt, orientation, online) = if let Ok(g) = ctx.state.read() {
                (
                    g.auto_live_tft_theme.clone(),
                    g.auto_live_tft_orientation,
                    g.last_identity.is_some(),
                )
            } else {
                (None, ScreenOrientation::Normal, false)
            };

            if online
                && !crate::windows_pc::is_user_idle(15)
                && let Some(theme) = theme_opt
                && let Ok(card) = tokio::task::spawn_blocking(move || build_live_card(&theme)).await
            {
                let key = (
                    card.title.clone(),
                    card.value.clone(),
                    card.subtitle.clone(),
                    card.footer.clone(),
                );
                if last_rendered.as_ref() != Some(&key) {
                    last_rendered = Some(key);
                    let _ = ctx.cmd_tx.send(HardwareCommand::UploadScreenCard {
                        card,
                        slot: 0,
                        orientation,
                    });
                }
            }
            tokio::time::sleep(Duration::from_secs(30)).await;
        }
    });
}

#[derive(Debug, Deserialize)]
pub struct LiveCardRequest {
    pub theme: Option<String>,
    pub orientation: Option<String>,
}

pub(super) async fn handle_screen_live_card(
    State(ctx): State<ApiContext>,
    Json(req): Json<LiveCardRequest>,
) -> impl IntoResponse {
    let theme = req.theme.as_deref().unwrap_or("pc");
    let card = build_live_card(theme);

    let orientation = req
        .orientation
        .as_deref()
        .map(ScreenOrientation::from_name)
        .unwrap_or(ScreenOrientation::Normal);

    if let Ok(mut g) = ctx.state.write() {
        g.auto_live_tft_theme = Some(theme.to_string());
        g.auto_live_tft_orientation = orientation;
    }

    let _ = ctx.cmd_tx.send(HardwareCommand::UploadScreenCard {
        card: card.clone(),
        slot: 0,
        orientation,
    });

    let png_data_url = card
        .render_png_bytes(orientation)
        .ok()
        .map(|b| format!("data:image/png;base64,{}", encode_base64(&b)));

    (
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "theme": theme,
            "title": card.title,
            "value": card.value,
            "subtitle": card.subtitle,
            "footer": card.footer,
            "png_data_url": png_data_url,
        })),
    )
}

#[derive(Debug, Deserialize)]
pub(super) struct PreviewCardRequest {
    title: Option<String>,
    value: Option<String>,
    subtitle: Option<String>,
    footer: Option<String>,
    accent_hex: Option<String>,
    bg_hex: Option<String>,
    orientation: Option<String>,
}

pub(super) async fn handle_screen_preview(Json(req): Json<PreviewCardRequest>) -> impl IntoResponse {
    let accent_color = req
        .accent_hex
        .as_deref()
        .and_then(|s| Rgb::from_hex(s).ok())
        .unwrap_or(Rgb::new(0, 190, 255));
    let bg_color = req
        .bg_hex
        .as_deref()
        .and_then(|s| Rgb::from_hex(s).ok())
        .unwrap_or(Rgb::new(14, 18, 28));
    let card = ScreenCard {
        title: req.title.unwrap_or_else(|| "FABIAN-PC".to_string()),
        value: req.value.unwrap_or_else(|| "READY".to_string()),
        subtitle: req.subtitle.unwrap_or_default(),
        footer: req.footer.unwrap_or_default(),
        accent_color,
        bg_color,
    };
    let orientation = req
        .orientation
        .as_deref()
        .map(ScreenOrientation::from_name)
        .unwrap_or(ScreenOrientation::Normal);
    match card.render_png_bytes(orientation) {
        Ok(bytes) => (
            StatusCode::OK,
            Json(json!({
                "ok": true,
                "png_data_url": format!("data:image/png;base64,{}", encode_base64(&bytes)),
            })),
        ),
        Err(e) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "ok": false, "error": e.to_string() })),
        ),
    }
}

pub(super) async fn handle_keyboard_layout() -> impl IntoResponse {
    use gamakay_protocol::layout_tk75_iso::{TK75_ISO_KEYS, UI_CANVAS_HEIGHT, UI_CANVAS_WIDTH};
    Json(json!({
        "ok": true,
        "width": UI_CANVAS_WIDTH,
        "height": UI_CANVAS_HEIGHT,
        "keys": TK75_ISO_KEYS.as_slice(),
    }))
}

pub(super) fn encode_base64(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    for chunk in input.chunks(3) {
        let b0 = u32::from(chunk[0]);
        let b1 = if chunk.len() > 1 {
            u32::from(chunk[1])
        } else {
            0
        };
        let b2 = if chunk.len() > 2 {
            u32::from(chunk[2])
        } else {
            0
        };
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((triple >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3F) as usize] as char);
        if chunk.len() > 1 {
            out.push(TABLE[((triple >> 6) & 0x3F) as usize] as char);
        } else {
            out.push('=');
        }
        if chunk.len() > 2 {
            out.push(TABLE[(triple & 0x3F) as usize] as char);
        } else {
            out.push('=');
        }
    }
    out
}

pub(super) async fn handle_trigger_ha_key(
    State(ctx): State<ApiContext>,
    Json(req): Json<TriggerHaKeyRequest>,
) -> impl IntoResponse {
    let ev = HaKeyEvent {
        action_id: req.action_id,
        event_type: if req.long_press {
            HaKeyEventType::LongPress
        } else {
            HaKeyEventType::Press
        },
        active_layer: 0,
    };
    let _ = ctx.event_tx.send(DaemonEvent::SmartHomeKey(ev));
    (StatusCode::OK, Json(json!({"ok": true, "event": ev})))
}

pub(super) async fn handle_ws_upgrade(
    ws: WebSocketUpgrade,
    State(ctx): State<ApiContext>,
) -> impl IntoResponse {
    ws.on_upgrade(move |socket| ws_client_loop(socket, ctx))
}

pub(super) async fn ws_client_loop(mut socket: WebSocket, ctx: ApiContext) {
    let mut rx = ctx.event_tx.subscribe();
    let mut winrt_rx = ctx.winrt_event_tx.subscribe();
    loop {
        tokio::select! {
            Ok(ev) = rx.recv() => {
                if let Ok(txt) = serde_json::to_string(&ev)
                    && socket.send(Message::Text(txt.into())).await.is_err()
                {
                    break;
                }
            }
            Ok(ev) = winrt_rx.recv() => {
                if let Ok(txt) = serde_json::to_string(&ev)
                    && socket.send(Message::Text(txt.into())).await.is_err()
                {
                    break;
                }
            }
            else => break,
        }
    }
}

#[derive(Debug, Deserialize)]
pub struct PowerToggleRequest {
    #[serde(alias = "desk_glow", alias = "on", alias = "state")]
    pub power: Option<bool>,
}

pub(super) async fn handle_set_ambilight_power(
    State(ctx): State<ApiContext>,
    Json(req): Json<PowerToggleRequest>,
) -> impl IntoResponse {
    let new_p = {
        let mut s = ctx.ambilight_state.write().expect("ambilight lock");
        let target = req.power.unwrap_or(!s.power);
        s.power = target;
        target
    };
    (StatusCode::OK, Json(json!({"ok": true, "power": new_p})))
}

pub(super) async fn handle_set_ambilight_desk_glow(
    State(ctx): State<ApiContext>,
    Json(req): Json<PowerToggleRequest>,
) -> impl IntoResponse {
    let new_g = {
        let mut s = ctx.ambilight_state.write().expect("ambilight lock");
        let target = req.power.unwrap_or(!s.desk_glow);
        s.desk_glow = target;
        target
    };
    (
        StatusCode::OK,
        Json(json!({"ok": true, "desk_glow": new_g})),
    )
}

pub(super) async fn handle_ambilight_mode(
    State(ctx): State<ApiContext>,
    Json(req): Json<AmbilightModeRequest>,
) -> impl IntoResponse {
    let mode = crate::ambilight::AmbilightMode::from_str(&req.mode);
    if let Ok(mut s) = ctx.ambilight_state.write() {
        s.mode = mode;
        s.power = true;
    }
    if mode == crate::ambilight::AmbilightMode::ScreenMirror
        && let Ok(mut g) = ctx.state.write()
    {
        g.requested_mode = LightingOwnerMode::ScreenAmbilight;
    }
    (
        StatusCode::OK,
        Json(json!({"ok": true, "mode": mode.as_str()})),
    )
}

pub(super) async fn handle_ambilight_tuning(
    State(ctx): State<ApiContext>,
    Json(req): Json<AmbilightTuningRequest>,
) -> impl IntoResponse {
    if let Ok(mut s) = ctx.ambilight_state.write() {
        if let Some(g) = req.gamma {
            s.gamma = g.clamp(0.1, 10.0);
        }
        if let Some(sm) = req.smoothness {
            s.smoothness = sm;
        }
        if let Some(bbr) = req.black_bar_removal {
            s.black_bar_removal = bbr;
        }
        if let Some(rev) = req.reverse_order {
            s.reverse_order = rev;
        }
        if let Some(ob) = req.over_brighten {
            s.over_brighten = ob.min(100);
        }
        if let Some(lt) = req.luminosity_threshold {
            s.luminosity_threshold = lt.min(50);
        }
    }
    if let Ok(mut cfg) = ctx.cfg.write() {
        if let Some(rev) = req.reverse_order {
            cfg.ambilight.reverse_order = rev;
        }
        if let Some(ob) = req.over_brighten {
            cfg.ambilight.over_brighten = ob.min(100);
        }
        if let Some(lt) = req.luminosity_threshold {
            cfg.ambilight.luminosity_threshold = lt.min(50);
        }
        if (req.reverse_order.is_some()
            || req.over_brighten.is_some()
            || req.luminosity_threshold.is_some())
            && let Some(ref path) = ctx.config_path
            && let Ok(toml_str) = cfg.to_pretty_toml()
        {
            let _ = std::fs::write(path, toml_str);
        }
    }
    (StatusCode::OK, Json(json!({"ok": true})))
}

pub(super) async fn handle_ambilight_identify(State(ctx): State<ApiContext>) -> impl IntoResponse {
    if let Ok(mut s) = ctx.ambilight_state.write() {
        s.trigger_identify(Duration::from_secs(3));
    }
    (
        StatusCode::OK,
        Json(json!({"ok": true, "message": "Ambilight identification triggered"})),
    )
}

