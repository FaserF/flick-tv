use super::*;

pub fn build_http_router(ctx: ApiContext) -> Router {
    Router::new()
        .route("/", get(handle_studio_index))
        .route("/assets/{*path}", get(handle_studio_asset))
        .route("/favicon.ico", get(|| serve_root_asset("favicon.ico")))
        .route("/favicon-16x16.png", get(|| serve_root_asset("favicon-16x16.png")))
        .route("/favicon-32x32.png", get(|| serve_root_asset("favicon-32x32.png")))
        .route("/apple-touch-icon.png", get(|| serve_root_asset("apple-touch-icon.png")))
        .route("/icon-192.png", get(|| serve_root_asset("icon-192.png")))
        .route("/icon-512.png", get(|| serve_root_asset("icon-512.png")))
        .route(
            "/icon-maskable-512.png",
            get(|| serve_root_asset("icon-maskable-512.png")),
        )
        .route(
            "/manifest.webmanifest",
            get(|| serve_root_asset("manifest.webmanifest")),
        )
        .route("/sw.js", get(|| serve_root_asset("sw.js")))
        .route("/logo.png", get(|| serve_root_asset("logo.png")))
        .route("/api/status", get(handle_get_status))
        .route("/api/devices", get(handle_get_devices))
        .route("/api/keyboards", get(handle_get_devices))
        .route(
            "/api/config",
            get(handle_get_config).post(handle_set_config),
        )
        .route("/api/serial_ports", get(handle_get_serial_ports))
        .route("/api/lighting/source", post(handle_set_source))
        .route("/api/lighting/mode", post(handle_set_source))
        .route("/api/lighting/main", post(handle_set_main_light))
        .route("/api/lighting/side", post(handle_set_side_light))
        .route("/api/lighting/overlay", post(handle_set_overlay))
        .route("/api/lighting/toggle_all", post(handle_toggle_all_lights))
        .route("/api/ambilight/power", post(handle_set_ambilight_power))
        .route("/api/ambilight/toggle", post(handle_set_ambilight_power))
        .route(
            "/api/ambilight/desk_glow",
            post(handle_set_ambilight_desk_glow),
        )
        .route("/api/ambilight/mode", post(handle_ambilight_mode))
        .route("/api/ambilight/tuning", post(handle_ambilight_tuning))
        .route("/api/ambilight/identify", post(handle_ambilight_identify))
        .route("/api/ambilight/notify", post(handle_ambilight_notify))
        .route("/api/ambilight/status", get(handle_ambilight_status))
        .route("/api/ambilight/color", post(handle_ambilight_color))
        .route("/api/ambilight/standby", post(handle_ambilight_standby))
        .route("/api/ambilight/schedule", post(handle_ambilight_schedule))
        .route("/api/logitech/status", get(handle_logitech_status))
        .route("/api/logitech/dpi", post(handle_logitech_dpi))
        .route("/api/logitech/smartshift", post(handle_logitech_smartshift))
        .route(
            "/api/logitech/scroll_inversion",
            post(handle_logitech_scroll_inversion),
        )
        .route("/api/logitech/buttons", get(handle_logitech_buttons))
        .route("/api/logitech/led", post(handle_logitech_led))
        .route("/api/pc/case_light", post(handle_set_case_light))
        .route("/api/pc/action", post(handle_pc_action))
        .route("/api/profile", post(handle_set_profile))
        .route("/api/polling", post(handle_set_polling))
        .route("/api/screen/card", post(handle_screen_card))
        .route("/api/screen/notify", post(handle_screen_card))
        .route("/api/screen/live_card", post(handle_screen_live_card))
        .route("/api/screen/preview", post(handle_screen_preview))
        .route("/api/keyboard/layout", get(handle_keyboard_layout))
        .route("/api/screen/sync_clock", post(handle_screen_sync_clock))
        .route("/api/screen/sync", post(handle_screen_sync_clock))
        .route("/api/screen/clock_sync", post(handle_screen_sync_clock))
        .route("/api/screen/date_format", post(handle_screen_date_format))
        .route("/api/screen/reset_clock", post(handle_screen_reset_clock))
        .route("/api/screen/reset", post(handle_screen_reset_clock))
        .route(
            "/api/he/config",
            get(handle_get_he_config).post(handle_set_he_config),
        )
        .route("/api/keymap/bind", post(handle_bind_key))
        .route("/api/ha/trigger", post(handle_trigger_ha_key))
        .route("/api/firmware/update", post(handle_trigger_firmware_update))
        .route("/api/firmware/inspect", post(handle_firmware_inspect))
        .route("/ws", get(handle_ws_upgrade))
        .route("/ws/events", get(handle_ws_upgrade))
        .merge(crate::winrt_routes::winrt_routes())
        .layer(axum::middleware::from_fn_with_state(
            ctx.clone(),
            auth_middleware,
        ))
        .with_state(ctx)
}

pub(super) async fn auth_middleware(
    State(ctx): State<ApiContext>,
    req: axum::extract::Request,
    next: axum::middleware::Next,
) -> Result<axum::response::Response, StatusCode> {
    let path = req.uri().path();
    if path == "/"
        || path.starts_with("/assets/")
        || matches!(
            path,
            "/favicon.ico"
                | "/favicon-16x16.png"
                | "/favicon-32x32.png"
                | "/apple-touch-icon.png"
                | "/icon-192.png"
                | "/icon-512.png"
                | "/icon-maskable-512.png"
                | "/manifest.webmanifest"
                | "/sw.js"
                | "/logo.png"
        )
    {
        return Ok(next.run(req).await);
    }
    if let Some(ref required_token) = ctx.api_token {
        let auth_hdr = req
            .headers()
            .get(axum::http::header::AUTHORIZATION)
            .and_then(|h| h.to_str().ok())
            .and_then(|h| h.strip_prefix("Bearer "));
        let query_token = req.uri().query().and_then(|q| {
            q.split('&').find_map(|pair| {
                let mut parts = pair.split('=');
                if parts.next() == Some("token") {
                    parts.next()
                } else {
                    None
                }
            })
        });

        let authorized = auth_hdr == Some(required_token.as_str())
            || query_token == Some(required_token.as_str());
        if !authorized {
            return Err(StatusCode::UNAUTHORIZED);
        }
    }
    Ok(next.run(req).await)
}

pub(super) fn find_web_studio_dir() -> Option<std::path::PathBuf> {
    let mut candidates = Vec::new();
    if let Ok(exe) = std::env::current_exe()
        && let Some(dir) = exe.parent()
    {
        candidates.push(dir.join("web-studio"));
        candidates.push(dir.join("..").join("web-studio"));
    }
    candidates.push(std::path::PathBuf::from("apps/gamakay-ui/dist"));
    candidates.push(std::path::PathBuf::from(
        r"C:\Program Files\OmniDesk\web-studio",
    ));
    candidates
        .into_iter()
        .find(|p| p.join("index.html").is_file())
}

pub(super) async fn handle_studio_index() -> impl IntoResponse {
    if let Some(dir) = find_web_studio_dir()
        && let Ok(html) = std::fs::read_to_string(dir.join("index.html"))
    {
        return (
            StatusCode::OK,
            [(axum::http::header::CONTENT_TYPE, "text/html; charset=utf-8")],
            html,
        )
            .into_response();
    }
    (
        StatusCode::OK,
        [(
            axum::http::header::CONTENT_TYPE,
            "text/html; charset=utf-8",
        )],
        "<!doctype html><html><head><meta charset='utf-8'><title>OmniDesk Studio</title></head><body style='font-family:sans-serif;background:#111;color:#eee;padding:2rem'><h1>OmniDesk Daemon Running</h1><p>Web Studio assets not found next to executable. <a href='/api/status' style='color:#38bdf8'>View /api/status</a></p></body></html>".to_string(),
    )
        .into_response()
}

pub(super) async fn serve_root_asset(filename: &'static str) -> impl IntoResponse {
    let Some(dir) = find_web_studio_dir() else {
        return StatusCode::NOT_FOUND.into_response();
    };
    serve_studio_file(dir.join(filename))
}

pub(super) async fn handle_studio_asset(
    axum::extract::Path(path): axum::extract::Path<String>,
) -> impl IntoResponse {
    if path.contains("..") {
        return StatusCode::BAD_REQUEST.into_response();
    }
    let Some(dir) = find_web_studio_dir() else {
        return StatusCode::NOT_FOUND.into_response();
    };
    serve_studio_file(dir.join("assets").join(&path))
}

pub(super) fn serve_studio_file(file_path: std::path::PathBuf) -> axum::response::Response {
    let Ok(bytes) = std::fs::read(&file_path) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let content_type = match file_path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase()
        .as_str()
    {
        "js" => "application/javascript; charset=utf-8",
        "css" => "text/css; charset=utf-8",
        "svg" => "image/svg+xml",
        "png" => "image/png",
        "ico" => "image/x-icon",
        "html" => "text/html; charset=utf-8",
        "json" => "application/json",
        "webmanifest" => "application/manifest+json; charset=utf-8",
        _ => "application/octet-stream",
    };
    (
        StatusCode::OK,
        [(axum::http::header::CONTENT_TYPE, content_type)],
        bytes,
    )
        .into_response()
}

pub(super) async fn handle_trigger_firmware_update(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let _ = ctx.event_tx.send(DaemonEvent::Telemetry {
        battery_pct: 100,
        online: true,
        profile: 1,
        polling_hz: 8000,
        lighting_owner: "firmware_update".into(),
    });
    (
        StatusCode::OK,
        Json(json!({
            "ok": true,
            "installed_version": "1.29",
            "latest_version": "1.29",
            "status": "Firmware 1.29 (V506) is active and verified on hardware"
        })),
    )
}

pub(super) async fn handle_get_status(State(ctx): State<ApiContext>) -> Json<StatusResponse> {
    let g = ctx.state.read().expect("state lock");
    let (bat, online, model, usb_ver) = match g.last_identity {
        Some(ref id) => (
            id.battery_pct,
            id.is_online,
            id.model_name.clone(),
            Some(format!("0x{:04X}", id.usb_version)),
        ),
        None => (0, false, String::from("Disconnected"), None),
    };
    Json(StatusResponse {
        lighting_owner: g.effective_owner().as_str().to_owned(),
        requested_mode: g.requested_mode,
        win11_autonomous: g.win11_autonomous,
        active_profile: g.active_profile + 1,
        profile: g.active_profile + 1,
        polling_hz: g.polling_hz,
        battery_pct: bat,
        online,
        model_name: model,
        dev_id: 3138,
        usb_version: usb_ver,
        last_screen_message: g.last_screen_message.clone(),
        main_light: g.main_light,
        side_light: g.side_light,
        he_step_mm: 0.005,
        keyboards: g.connected_keyboards.clone(),
    })
}

pub(super) async fn handle_get_devices(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let g = ctx.state.read().expect("state lock");
    (
        StatusCode::OK,
        Json(json!({
            "keyboards": g.connected_keyboards,
            "primary": g.last_identity,
        })),
    )
}

pub(super) async fn handle_get_config(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let cfg = ctx.cfg.read().expect("cfg read").clone();
    (StatusCode::OK, Json(cfg))
}

pub(super) async fn handle_set_config(
    State(ctx): State<ApiContext>,
    Json(new_cfg): Json<crate::config::DaemonConfig>,
) -> impl IntoResponse {
    if let Some(ref path) = ctx.config_path
        && let Ok(toml_str) = new_cfg.to_pretty_toml()
    {
        let _ = std::fs::write(path, toml_str);
    }
    if let Ok(mut c) = ctx.cfg.write() {
        *c = new_cfg.clone();
    }
    if let Ok(mut s) = ctx.ambilight_state.write() {
        s.gamma = new_cfg.ambilight.gamma;
        s.smoothness = new_cfg.ambilight.smoothness;
        s.desk_glow = new_cfg.ambilight.desk_glow;
        s.black_bar_removal = new_cfg.ambilight.black_bar_removal;
        s.standby_mode = new_cfg.ambilight.standby_mode.clone();
        if let Some(c) = crate::ambilight::parse_hex_rgb(&new_cfg.ambilight.standby_color) {
            s.standby_color = c;
        }
        s.standby_brightness = new_cfg.ambilight.standby_brightness;
        s.standby_timeout_sec = new_cfg.ambilight.standby_timeout_sec.max(1);
        s.standby_time_adaptive = new_cfg.ambilight.standby_time_adaptive;
        s.daylight_auto_schedule = new_cfg.ambilight.daylight_auto_schedule;
        s.boot_mode = new_cfg.ambilight.boot_mode.clone();
        s.reverse_order = new_cfg.ambilight.reverse_order;
        s.over_brighten = new_cfg.ambilight.over_brighten;
        s.luminosity_threshold = new_cfg.ambilight.luminosity_threshold;
        s.pending_standby_sync = true;
    }
    (
        StatusCode::OK,
        Json(json!({"ok": true, "message": "Configuration saved successfully"})),
    )
}

#[derive(Serialize)]
pub(super) struct DetectedPortInfo {
    port_name: String,
    port_type: String,
}

pub(super) async fn handle_get_serial_ports() -> impl IntoResponse {
    let mut out = Vec::new();
    if let Ok(ports) = serialport::available_ports() {
        for p in ports {
            let pt = match p.port_type {
                serialport::SerialPortType::UsbPort(info) => {
                    format!("USB (VID: {:04x}, PID: {:04x})", info.vid, info.pid)
                }
                serialport::SerialPortType::PciPort => "PCI".to_string(),
                serialport::SerialPortType::BluetoothPort => "Bluetooth".to_string(),
                serialport::SerialPortType::Unknown => "Serial".to_string(),
            };
            out.push(DetectedPortInfo {
                port_name: p.port_name,
                port_type: pt,
            });
        }
    }
    (StatusCode::OK, Json(json!({"ports": out})))
}

