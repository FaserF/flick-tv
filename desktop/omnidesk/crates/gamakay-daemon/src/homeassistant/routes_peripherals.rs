use super::*;

pub(super) async fn handle_ambilight_status(State(ctx): State<ApiContext>) -> impl IntoResponse {
    if let Ok(s) = ctx.ambilight_state.read() {
        let solar = crate::ambilight::current_solar_schedule(s.standby_brightness);
        return Json(json!({
            "ok": true,
            "power": s.power,
            "mode": s.mode.as_str(),
            "brightness": s.brightness,
            "gamma": s.gamma,
            "smoothness": s.smoothness,
            "desk_glow": s.desk_glow,
            "black_bar_removal": s.black_bar_removal,
            "standby_mode": s.standby_mode,
            "standby_color": crate::ambilight::format_hex_rgb(s.standby_color),
            "standby_brightness": s.standby_brightness,
            "standby_timeout_sec": s.standby_timeout_sec,
            "standby_time_adaptive": s.standby_time_adaptive,
            "daylight_auto_schedule": s.daylight_auto_schedule,
            "boot_mode": s.boot_mode,
            "reverse_order": s.reverse_order,
            "over_brighten": s.over_brighten,
            "luminosity_threshold": s.luminosity_threshold,
            "solar": solar,
            "moodlight_color": {
                "r": s.moodlight_color.r,
                "g": s.moodlight_color.g,
                "b": s.moodlight_color.b,
            },
        }));
    }
    Json(json!({ "ok": false }))
}

#[derive(Debug, Deserialize)]
pub(super) struct AmbilightColorRequest {
    r: Option<u8>,
    g: Option<u8>,
    b: Option<u8>,
    brightness: Option<u8>,
    switch_mode: Option<bool>,
}

pub(super) async fn handle_ambilight_color(
    State(ctx): State<ApiContext>,
    Json(req): Json<AmbilightColorRequest>,
) -> impl IntoResponse {
    if let Ok(mut s) = ctx.ambilight_state.write() {
        if let (Some(r), Some(g), Some(b)) = (req.r, req.g, req.b) {
            s.moodlight_color = Rgb::new(r, g, b);
        }
        if let Some(bri) = req.brightness {
            s.brightness = bri.min(100);
        }
        if req.switch_mode.unwrap_or(true) && req.r.is_some() {
            s.mode = crate::ambilight::AmbilightMode::Moodlight;
            s.power = true;
        }
    }
    (StatusCode::OK, Json(json!({ "ok": true })))
}

#[derive(Debug, Deserialize)]
pub(super) struct AmbilightStandbyRequest {
    standby_mode: Option<String>,
    standby_color: Option<String>,
    standby_brightness: Option<u8>,
    standby_timeout_sec: Option<u8>,
    standby_time_adaptive: Option<bool>,
    boot_mode: Option<String>,
}

pub(super) async fn handle_ambilight_standby(
    State(ctx): State<ApiContext>,
    Json(req): Json<AmbilightStandbyRequest>,
) -> impl IntoResponse {
    if let Ok(mut s) = ctx.ambilight_state.write() {
        if let Some(ref m) = req.standby_mode {
            s.standby_mode = m.clone();
        }
        if let Some(ref hex) = req.standby_color
            && let Some(rgb) = crate::ambilight::parse_hex_rgb(hex)
        {
            s.standby_color = rgb;
        }
        if let Some(bri) = req.standby_brightness {
            s.standby_brightness = bri;
        }
        if let Some(t) = req.standby_timeout_sec {
            s.standby_timeout_sec = t.max(1);
        }
        if let Some(adapt) = req.standby_time_adaptive {
            s.standby_time_adaptive = adapt;
        }
        if let Some(ref bm) = req.boot_mode {
            s.boot_mode = bm.clone();
        }
        s.pending_standby_sync = true;
    }

    if let Ok(mut cfg) = ctx.cfg.write() {
        if let Some(m) = req.standby_mode {
            cfg.ambilight.standby_mode = m;
        }
        if let Some(hex) = req.standby_color {
            cfg.ambilight.standby_color = hex;
        }
        if let Some(bri) = req.standby_brightness {
            cfg.ambilight.standby_brightness = bri;
        }
        if let Some(t) = req.standby_timeout_sec {
            cfg.ambilight.standby_timeout_sec = t.max(1);
        }
        if let Some(adapt) = req.standby_time_adaptive {
            cfg.ambilight.standby_time_adaptive = adapt;
        }
        if let Some(bm) = req.boot_mode {
            cfg.ambilight.boot_mode = bm;
        }
        if let Some(ref path) = ctx.config_path
            && let Ok(toml_str) = cfg.to_pretty_toml()
        {
            let _ = std::fs::write(path, toml_str);
        }
    }

    (StatusCode::OK, Json(json!({ "ok": true })))
}

#[derive(Debug, Deserialize)]
pub(super) struct AmbilightScheduleRequest {
    daylight_auto_schedule: bool,
}

pub(super) async fn handle_ambilight_schedule(
    State(ctx): State<ApiContext>,
    Json(req): Json<AmbilightScheduleRequest>,
) -> impl IntoResponse {
    if let Ok(mut s) = ctx.ambilight_state.write() {
        s.daylight_auto_schedule = req.daylight_auto_schedule;
        if req.daylight_auto_schedule {
            let solar = crate::ambilight::current_solar_schedule(s.standby_brightness);
            s.power = !solar.is_daylight;
        }
    }

    if let Ok(mut cfg) = ctx.cfg.write() {
        cfg.ambilight.daylight_auto_schedule = req.daylight_auto_schedule;
        if let Some(ref path) = ctx.config_path
            && let Ok(toml_str) = cfg.to_pretty_toml()
        {
            let _ = std::fs::write(path, toml_str);
        }
    }

    (StatusCode::OK, Json(json!({ "ok": true })))
}

pub(super) async fn handle_logitech_status(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let guard = ctx.logitech.read().await;
    if let Some(ref ctrl) = *guard {
        let st = ctrl.status.read().await.clone();
        return (StatusCode::OK, Json(json!({ "ok": true, "mouse": st })));
    }
    (
        StatusCode::OK,
        Json(json!({
            "ok": false,
            "mouse": crate::logitech::LogitechMouseStatus {
                online: false,
                ..Default::default()
            }
        })),
    )
}

#[derive(Debug, Deserialize)]
pub(super) struct LogitechDpiRequest {
    dpi: u16,
}

pub(super) async fn handle_logitech_dpi(
    State(ctx): State<ApiContext>,
    Json(req): Json<LogitechDpiRequest>,
) -> impl IntoResponse {
    let guard = ctx.logitech.read().await;
    if let Some(ref ctrl) = *guard {
        match ctrl.set_dpi(req.dpi).await {
            Ok(()) => {
                let st = ctrl.status.read().await.clone();
                return (StatusCode::OK, Json(json!({ "ok": true, "mouse": st })));
            }
            Err(e) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(json!({ "ok": false, "error": e })),
                );
            }
        }
    }
    (
        StatusCode::SERVICE_UNAVAILABLE,
        Json(json!({ "ok": false, "error": "Logitech mouse not connected" })),
    )
}

#[derive(Debug, Deserialize)]
pub(super) struct LogitechSmartShiftRequest {
    mode: Option<String>,
    sensitivity: Option<u8>,
}

pub(super) async fn handle_logitech_smartshift(
    State(ctx): State<ApiContext>,
    Json(req): Json<LogitechSmartShiftRequest>,
) -> impl IntoResponse {
    let guard = ctx.logitech.read().await;
    if let Some(ref ctrl) = *guard {
        if let Some(mode) = req.mode.as_deref() {
            let _ = ctrl.set_smartshift_mode(mode).await;
        }
        if let Some(sens) = req.sensitivity {
            let _ = ctrl.set_smartshift_sensitivity(sens).await;
        }
        let st = ctrl.status.read().await.clone();
        return (StatusCode::OK, Json(json!({ "ok": true, "mouse": st })));
    }
    (
        StatusCode::SERVICE_UNAVAILABLE,
        Json(json!({ "ok": false, "error": "Logitech mouse not connected" })),
    )
}

#[derive(Debug, Deserialize)]
pub(super) struct LogitechScrollInversionRequest {
    inverted: bool,
}

pub(super) async fn handle_logitech_scroll_inversion(
    State(ctx): State<ApiContext>,
    Json(req): Json<LogitechScrollInversionRequest>,
) -> impl IntoResponse {
    let guard = ctx.logitech.read().await;
    if let Some(ref ctrl) = *guard {
        match ctrl.set_scroll_inversion(req.inverted).await {
            Ok(()) => {
                let st = ctrl.status.read().await.clone();
                return (StatusCode::OK, Json(json!({ "ok": true, "mouse": st })));
            }
            Err(e) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(json!({ "ok": false, "error": e })),
                );
            }
        }
    }
    (
        StatusCode::SERVICE_UNAVAILABLE,
        Json(json!({ "ok": false, "error": "Logitech mouse not connected" })),
    )
}

#[derive(Deserialize)]
pub(super) struct LogitechLedRequest {
    on: Option<bool>,
    brightness: Option<u8>,
    color: Option<String>,
}

pub(super) async fn handle_logitech_led(
    State(ctx): State<ApiContext>,
    Json(req): Json<LogitechLedRequest>,
) -> impl IntoResponse {
    let guard = ctx.logitech.read().await;
    if let Some(ref ctrl) = *guard {
        match ctrl.set_led(req.on, req.brightness, req.color.as_deref()).await {
            Ok(st) => {
                return (StatusCode::OK, Json(json!({ "ok": true, "mouse": st })));
            }
            Err(e) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(json!({ "ok": false, "error": e })),
                );
            }
        }
    }
    (
        StatusCode::SERVICE_UNAVAILABLE,
        Json(json!({ "ok": false, "error": "Logitech mouse not connected" })),
    )
}

pub(super) async fn handle_logitech_buttons(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let guard = ctx.logitech.read().await;
    if let Some(ref ctrl) = *guard {
        let buttons = ctrl.get_reprog_controls().await;
        return (
            StatusCode::OK,
            Json(json!({ "ok": true, "buttons": buttons })),
        );
    }
    (StatusCode::OK, Json(json!({ "ok": false, "buttons": [] })))
}

// -----------------------------------------------------------------------------
// Home Assistant MQTT Auto-Discovery Loop (`rumqttc`)
// -----------------------------------------------------------------------------

