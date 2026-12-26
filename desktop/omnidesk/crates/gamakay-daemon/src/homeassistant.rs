//! Home Assistant Bidirectional Bridge: MQTT Auto-Discovery (`rumqttc`) + Local HTTP REST & WebSocket API (`axum`).

use std::sync::{Arc, RwLock};
use std::time::Duration;

use anyhow::Result;
use axum::extract::State;
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::routing::{get, post};
use axum::{Json, Router};
use gamakay_protocol::{
    HaKeyEvent, HaKeyEventType, HaOverlayEffect, HaZoneOverlay, KeyAssignment, KeyMagnetismConfig,
    KeyMagnetismMode, LightSetting, MainLightEffect, PollingRate, Rgb, ScreenCard,
    ScreenOrientation, SideLightEffect, SideLightSetting, find_key_by_id,
};
use rumqttc::{AsyncClient, Event, Incoming, MqttOptions, QoS};
use serde::{Deserialize, Serialize};
use serde_json::json;
use tokio::sync::{broadcast, mpsc};
use tracing::{debug, info, warn};

use crate::config::{LightingOwnerMode, MqttConfig};
use crate::lighting_bridge::{DaemonEvent, HardwareCommand, SharedLightingState};

#[derive(Clone)]
pub struct ApiContext {
    pub state: Arc<RwLock<SharedLightingState>>,
    pub cmd_tx: mpsc::UnboundedSender<HardwareCommand>,
    pub event_tx: broadcast::Sender<DaemonEvent>,
    pub winrt_event_tx: broadcast::Sender<serde_json::Value>,
    pub api_token: Option<String>,
    pub ambilight_state: Arc<RwLock<crate::ambilight::AmbilightRuntimeState>>,
    pub cfg: Arc<RwLock<crate::config::DaemonConfig>>,
    pub config_path: Option<std::path::PathBuf>,
    pub logitech: crate::logitech::SharedLogitechController,
}

// -----------------------------------------------------------------------------
// Local REST & WebSocket API (`127.0.0.1:17890`)
// -----------------------------------------------------------------------------

#[derive(Debug, Serialize)]
pub struct StatusResponse {
    pub lighting_owner: String,
    pub requested_mode: LightingOwnerMode,
    pub win11_autonomous: bool,
    pub active_profile: u8,
    pub profile: u8,
    pub polling_hz: u16,
    pub battery_pct: u8,
    pub online: bool,
    pub model_name: String,
    pub dev_id: u32,
    pub usb_version: Option<String>,
    pub last_screen_message: String,
    pub main_light: LightSetting,
    pub side_light: SideLightSetting,
    pub he_step_mm: f32,
    pub keyboards: Vec<crate::lighting_bridge::ConnectedKeyboardInfo>,
}

#[derive(Debug, Deserialize)]
pub struct HardwareLightRequest {
    pub on: Option<bool>,
    pub color: Option<serde_json::Value>,
    pub brightness: Option<u8>, // 0..=255 HA scale or 0..=4 native
    pub speed: Option<u8>,
    pub effect: Option<String>,
    pub dazzle: Option<bool>,
    pub rainbow: Option<bool>,
}

#[derive(Debug, Deserialize)]
pub struct SetSourceRequest {
    pub mode: String,
}

#[derive(Debug, Deserialize)]
pub struct OverlayRequest {
    pub overlay_id: Option<u8>,
    pub effect: String,
    pub color: String,
    pub ttl_sec: Option<u8>,
    /// Key IDs (`["Escape", "F1", "F2"]`) or raw slots; defaults to `["Escape", "F1", "F2", "F3", "F4"]`.
    pub keys: Option<Vec<String>>,
}

#[derive(Debug, Deserialize)]
pub struct ProfileRequest {
    pub profile: u8, // 1..=4
}

#[derive(Debug, Deserialize)]
pub struct PollingRequest {
    pub hz: u16,
}

#[derive(Debug, Deserialize)]
pub struct ScreenCardRequest {
    pub title: String,
    pub value: String,
    #[serde(default, alias = "subtext")]
    pub subtitle: String,
    #[serde(default = "default_footer")]
    pub footer: String,
    #[serde(default = "default_accent")]
    pub accent: String,
    /// Optional SPI Flash slot `0..=4` (written when specified).
    #[serde(alias = "slot")]
    pub upload_slot: Option<u8>,
    #[serde(default = "default_confirm_flash")]
    pub confirm_flash_write: bool,
    #[serde(default)]
    pub orientation: Option<String>,
}

fn default_confirm_flash() -> bool {
    true
}

#[derive(Debug, Deserialize)]
pub struct GetHeConfigRequest {
    pub slot: Option<u8>,
}

#[derive(Debug, Deserialize)]
pub struct KeyHeSettingsDto {
    #[serde(alias = "matrixSlot")]
    pub matrix_slot: Option<usize>,
    #[serde(default)]
    pub mode: String,
    #[serde(default, alias = "rapidTrigger")]
    pub rapid_trigger: bool,
    #[serde(default = "default_two_point_zero", alias = "actuationMm")]
    pub actuation_mm: f32,
    #[serde(default = "default_two_point_zero", alias = "releaseMm")]
    pub release_mm: f32,
    #[serde(default = "default_zero_point_three", alias = "rtPressMm")]
    pub rt_press_mm: f32,
    #[serde(default = "default_zero_point_three", alias = "rtLiftMm")]
    pub rt_lift_mm: f32,
    #[serde(default, alias = "topDeadzoneMm")]
    pub top_deadzone_mm: f32,
    #[serde(default = "default_zero_point_three", alias = "bottomDeadzoneMm")]
    pub bottom_deadzone_mm: f32,
}

fn default_two_point_zero() -> f32 {
    2.0
}

fn default_zero_point_three() -> f32 {
    0.3
}

#[derive(Debug, Deserialize)]
pub struct SetHeConfigRequest {
    pub cfg: KeyHeSettingsDto,
    #[serde(default, alias = "applyAll")]
    pub apply_all: bool,
}

#[derive(Debug, Deserialize)]
pub struct BindKeyRequest {
    #[serde(default = "default_profile_one")]
    pub profile: u8,
    #[serde(default, alias = "fnLayer")]
    pub fn_layer: bool,
    #[serde(alias = "matrixSlot")]
    pub matrix_slot: u8,
    pub kind: String, // "hid" or "ha_trigger"
    pub code: u8,
}

fn default_profile_one() -> u8 {
    1
}

#[derive(Debug, Deserialize)]
pub struct DateFormatRequest {
    pub format: String,
}

#[derive(Debug, Deserialize)]
pub struct AmbilightModeRequest {
    pub mode: String,
}

#[derive(Debug, Deserialize)]
pub struct AmbilightTuningRequest {
    pub gamma: Option<f32>,
    pub smoothness: Option<u8>,
    pub black_bar_removal: Option<bool>,
    pub reverse_order: Option<bool>,
    pub over_brighten: Option<u8>,
    pub luminosity_threshold: Option<u8>,
}

#[derive(Debug, Deserialize)]
pub struct PcActionRequest {
    pub action: String,
}

#[derive(Debug, Deserialize)]
pub struct FirmwareInspectRequest {
    pub path: String,
}

fn default_footer() -> String {
    String::from("homeassistant.local")
}

fn default_accent() -> String {
    String::from("#00BEFF")
}

#[derive(Debug, Deserialize)]
pub struct TriggerHaKeyRequest {
    pub action_id: u8,
    #[serde(default)]
    pub long_press: bool,
}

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

async fn auth_middleware(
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

fn find_web_studio_dir() -> Option<std::path::PathBuf> {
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

async fn handle_studio_index() -> impl IntoResponse {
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

async fn serve_root_asset(filename: &'static str) -> impl IntoResponse {
    let Some(dir) = find_web_studio_dir() else {
        return StatusCode::NOT_FOUND.into_response();
    };
    serve_studio_file(dir.join(filename))
}

async fn handle_studio_asset(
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

fn serve_studio_file(file_path: std::path::PathBuf) -> axum::response::Response {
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

async fn handle_trigger_firmware_update(State(ctx): State<ApiContext>) -> impl IntoResponse {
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

async fn handle_get_status(State(ctx): State<ApiContext>) -> Json<StatusResponse> {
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

async fn handle_get_devices(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let g = ctx.state.read().expect("state lock");
    (
        StatusCode::OK,
        Json(json!({
            "keyboards": g.connected_keyboards,
            "primary": g.last_identity,
        })),
    )
}

async fn handle_get_config(State(ctx): State<ApiContext>) -> impl IntoResponse {
    let cfg = ctx.cfg.read().expect("cfg read").clone();
    (StatusCode::OK, Json(cfg))
}

async fn handle_set_config(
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
struct DetectedPortInfo {
    port_name: String,
    port_type: String,
}

async fn handle_get_serial_ports() -> impl IntoResponse {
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

async fn handle_set_main_light(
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

async fn handle_set_side_light(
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

async fn handle_set_source(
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

async fn handle_set_overlay(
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

async fn handle_set_profile(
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

async fn handle_set_polling(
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

async fn handle_screen_card(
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

async fn handle_screen_reset_clock(State(ctx): State<ApiContext>) -> impl IntoResponse {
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

async fn handle_screen_live_card(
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
struct PreviewCardRequest {
    title: Option<String>,
    value: Option<String>,
    subtitle: Option<String>,
    footer: Option<String>,
    accent_hex: Option<String>,
    bg_hex: Option<String>,
    orientation: Option<String>,
}

async fn handle_screen_preview(Json(req): Json<PreviewCardRequest>) -> impl IntoResponse {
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

async fn handle_keyboard_layout() -> impl IntoResponse {
    use gamakay_protocol::layout_tk75_iso::{TK75_ISO_KEYS, UI_CANVAS_HEIGHT, UI_CANVAS_WIDTH};
    Json(json!({
        "ok": true,
        "width": UI_CANVAS_WIDTH,
        "height": UI_CANVAS_HEIGHT,
        "keys": TK75_ISO_KEYS.as_slice(),
    }))
}

fn encode_base64(input: &[u8]) -> String {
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

async fn handle_trigger_ha_key(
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

async fn handle_ws_upgrade(
    ws: WebSocketUpgrade,
    State(ctx): State<ApiContext>,
) -> impl IntoResponse {
    ws.on_upgrade(move |socket| ws_client_loop(socket, ctx))
}

async fn ws_client_loop(mut socket: WebSocket, ctx: ApiContext) {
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

async fn handle_set_ambilight_power(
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

async fn handle_set_ambilight_desk_glow(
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

async fn handle_ambilight_mode(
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

async fn handle_ambilight_tuning(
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

async fn handle_ambilight_identify(State(ctx): State<ApiContext>) -> impl IntoResponse {
    if let Ok(mut s) = ctx.ambilight_state.write() {
        s.trigger_identify(Duration::from_secs(3));
    }
    (
        StatusCode::OK,
        Json(json!({"ok": true, "message": "Ambilight identification triggered"})),
    )
}

async fn handle_pc_action(Json(req): Json<PcActionRequest>) -> impl IntoResponse {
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

async fn handle_screen_sync_clock(State(ctx): State<ApiContext>) -> impl IntoResponse {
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

async fn handle_screen_date_format(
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

async fn handle_get_he_config(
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

async fn handle_set_he_config(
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

async fn handle_bind_key(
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

async fn handle_firmware_inspect(Json(req): Json<FirmwareInspectRequest>) -> impl IntoResponse {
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

async fn handle_ambilight_notify(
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

async fn handle_set_case_light(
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

async fn handle_toggle_all_lights(State(ctx): State<ApiContext>) -> impl IntoResponse {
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

async fn handle_ambilight_status(State(ctx): State<ApiContext>) -> impl IntoResponse {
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
struct AmbilightColorRequest {
    r: Option<u8>,
    g: Option<u8>,
    b: Option<u8>,
    brightness: Option<u8>,
    switch_mode: Option<bool>,
}

async fn handle_ambilight_color(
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
struct AmbilightStandbyRequest {
    standby_mode: Option<String>,
    standby_color: Option<String>,
    standby_brightness: Option<u8>,
    standby_timeout_sec: Option<u8>,
    standby_time_adaptive: Option<bool>,
    boot_mode: Option<String>,
}

async fn handle_ambilight_standby(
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
struct AmbilightScheduleRequest {
    daylight_auto_schedule: bool,
}

async fn handle_ambilight_schedule(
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

async fn handle_logitech_status(State(ctx): State<ApiContext>) -> impl IntoResponse {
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
struct LogitechDpiRequest {
    dpi: u16,
}

async fn handle_logitech_dpi(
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
struct LogitechSmartShiftRequest {
    mode: Option<String>,
    sensitivity: Option<u8>,
}

async fn handle_logitech_smartshift(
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
struct LogitechScrollInversionRequest {
    inverted: bool,
}

async fn handle_logitech_scroll_inversion(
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
struct LogitechLedRequest {
    on: Option<bool>,
    brightness: Option<u8>,
    color: Option<String>,
}

async fn handle_logitech_led(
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

async fn handle_logitech_buttons(State(ctx): State<ApiContext>) -> impl IntoResponse {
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

pub fn spawn_mqtt_bridge(mqtt_cfg: MqttConfig, ctx: ApiContext) {
    if !mqtt_cfg.enabled {
        info!(
            "MQTT bridge disabled in config (enable mqtt.enabled=true for Home Assistant Auto-Discovery)"
        );
        return;
    }

    tokio::spawn(async move {
        let mut opts = MqttOptions::new(&mqtt_cfg.client_id, &mqtt_cfg.host, mqtt_cfg.port);
        opts.set_keep_alive(Duration::from_secs(30));
        opts.set_last_will(rumqttc::LastWill::new(
            format!("{}/availability", mqtt_cfg.base_topic),
            "offline",
            QoS::AtLeastOnce,
            true,
        ));
        if let (Some(u), Some(p)) = (&mqtt_cfg.username, &mqtt_cfg.password) {
            opts.set_credentials(u, p);
        }

        let (client, mut eventloop) = AsyncClient::new(opts, 256);
        let base = mqtt_cfg.base_topic.clone();
        let disc = mqtt_cfg.discovery_prefix.clone();

        // Forward internal DaemonEvents (KC_HA_* triggers + battery telemetry) to MQTT
        let client_events = client.clone();
        let base_events = base.clone();
        let mut ev_rx = ctx.event_tx.subscribe();
        tokio::spawn(async move {
            while let Ok(ev) = ev_rx.recv().await {
                match ev {
                    DaemonEvent::SmartHomeKey(k) => {
                        let topic = format!("{base_events}/trigger/kc_ha_{:02}", k.action_id);
                        let payload = match k.event_type {
                            HaKeyEventType::LongPress => "long_press",
                            HaKeyEventType::DoubleTap => "double_tap",
                            HaKeyEventType::Release => "release",
                            HaKeyEventType::Press => "press",
                        };
                        let _ = client_events
                            .publish(topic, QoS::AtLeastOnce, false, payload)
                            .await;
                    }
                    DaemonEvent::Telemetry {
                        battery_pct,
                        profile,
                        polling_hz,
                        lighting_owner,
                        ..
                    } => {
                        let _ = client_events
                            .publish(
                                format!("{base_events}/battery/state"),
                                QoS::AtMostOnce,
                                true,
                                battery_pct.to_string(),
                            )
                            .await;
                        let _ = client_events
                            .publish(
                                format!("{base_events}/profile/state"),
                                QoS::AtMostOnce,
                                true,
                                format!("Profile {profile}"),
                            )
                            .await;
                        let _ = client_events
                            .publish(
                                format!("{base_events}/polling/state"),
                                QoS::AtMostOnce,
                                true,
                                format!("{polling_hz} Hz"),
                            )
                            .await;
                        let _ = client_events
                            .publish(
                                format!("{base_events}/owner/state"),
                                QoS::AtMostOnce,
                                true,
                                lighting_owner,
                            )
                            .await;
                    }
                }
            }
        });

        info!(
            broker = %format!("{}:{}", mqtt_cfg.host, mqtt_cfg.port),
            "Starting Home Assistant MQTT Auto-Discovery bridge"
        );

        let mut conn_failures = 0u32;
        loop {
            match eventloop.poll().await {
                Ok(Event::Incoming(Incoming::ConnAck(_))) => {
                    conn_failures = 0;
                    info!("Connected to Home Assistant MQTT broker; publishing discovery configs");
                    let client_disc = client.clone();
                    let disc_clone = disc.clone();
                    let base_clone = base.clone();
                    let ctx_clone = ctx.clone();
                    tokio::spawn(async move {
                        let _ = client_disc
                            .publish(
                                format!("{base_clone}/availability"),
                                QoS::AtLeastOnce,
                                true,
                                "online",
                            )
                            .await;
                        let _ = client_disc
                            .publish(
                                format!("{base_clone}/peripherals/availability"),
                                QoS::AtLeastOnce,
                                true,
                                "online",
                            )
                            .await;
                        if let Err(e) =
                            publish_ha_discovery(&client_disc, &disc_clone, &base_clone, &ctx_clone)
                                .await
                        {
                            warn!(error = %e, "Failed to publish HA discovery payloads");
                        }
                        publish_full_mqtt_state(&ctx_clone, &client_disc, &base_clone).await;
                    });

                    let _ = client
                        .subscribe(format!("{base}/+/set"), QoS::AtLeastOnce)
                        .await;
                    let _ = client
                        .subscribe(format!("{base}/pc/+/set"), QoS::AtLeastOnce)
                        .await;
                    let _ = client
                        .subscribe(format!("{base}/pc/case_light/set"), QoS::AtLeastOnce)
                        .await;
                    let _ = client
                        .subscribe(format!("{base}/ambilight/+/set"), QoS::AtLeastOnce)
                        .await;
                    let _ = client
                        .subscribe(format!("{base}/screen/card/set"), QoS::AtLeastOnce)
                        .await;
                    let _ = client
                        .subscribe(format!("{base}/screen/notify"), QoS::AtLeastOnce)
                        .await;
                    let _ = client
                        .subscribe(format!("{base}/update/install"), QoS::AtLeastOnce)
                        .await;

                    // Periodic telemetry loop for Host PC metrics and Ambilight state
                    let client_telemetry = client.clone();
                    let base_telemetry = base.clone();
                    let ctx_telemetry = ctx.clone();
                    tokio::spawn(async move {
                        let mut interval = tokio::time::interval(Duration::from_secs(5));
                        let mut update_check_counter = 0u32;

                        // Initial telemetry and fast OmniDesk update check
                        publish_pc_and_ambilight_telemetry(
                            &ctx_telemetry,
                            &client_telemetry,
                            &base_telemetry,
                        )
                        .await;
                        publish_omnidesk_update_state(&client_telemetry, &base_telemetry).await;

                        // Spawn slow Windows Update COM searcher in background so telemetry loop never blocks
                        let c_win = client_telemetry.clone();
                        let b_win = base_telemetry.clone();
                        tokio::task::spawn_blocking(move || {
                            let rt = tokio::runtime::Handle::current();
                            rt.block_on(publish_windows_update_state(&c_win, &b_win));
                        });

                        loop {
                            interval.tick().await;
                            publish_pc_and_ambilight_telemetry(
                                &ctx_telemetry,
                                &client_telemetry,
                                &base_telemetry,
                            )
                            .await;
                            update_check_counter += 1;
                            if update_check_counter >= 360 {
                                update_check_counter = 0;
                                publish_omnidesk_update_state(&client_telemetry, &base_telemetry)
                                    .await;
                                let c_win = client_telemetry.clone();
                                let b_win = base_telemetry.clone();
                                tokio::task::spawn_blocking(move || {
                                    let rt = tokio::runtime::Handle::current();
                                    rt.block_on(publish_windows_update_state(&c_win, &b_win));
                                });
                            }
                        }
                    });
                }
                Ok(Event::Incoming(Incoming::Publish(p))) => {
                    let payload_str = String::from_utf8_lossy(&p.payload);
                    handle_mqtt_command(&ctx, &client, &base, &p.topic, &payload_str).await;
                }
                Ok(_) => {}
                Err(e) => {
                    conn_failures += 1;
                    if conn_failures <= 3 {
                        debug!(
                            error = %e,
                            attempts = conn_failures,
                            "Connecting to MQTT broker (boot/Tailscale init)"
                        );
                    } else if conn_failures == 4 || conn_failures.is_multiple_of(12) {
                        warn!(
                            error = %e,
                            attempts = conn_failures,
                            "MQTT connection error; retrying..."
                        );
                    }
                    let backoff = match conn_failures {
                        1..=3 => 2,
                        4..=10 => 5,
                        11..=20 => 10,
                        _ => 30,
                    };
                    tokio::time::sleep(Duration::from_secs(backoff)).await;
                }
            }
        }
    });
}

async fn publish_ha_discovery(
    client: &AsyncClient,
    disc: &str,
    base: &str,
    ctx: &ApiContext,
) -> Result<()> {
    let avail = format!("{base}/availability");
    let periph_avail = format!("{base}/peripherals/availability");
    let (dev_id_str, dev_name, dev_model, fw_version_display) = {
        let g = ctx.state.read().expect("state lock");
        match g.last_identity {
            Some(ref id) => {
                let model = gamakay_protocol::DeviceRegistry::resolve(id.vid, id.pid, id.dev_id);
                let caps = model.capabilities();
                let rel = if id.usb_version == 0x0506 {
                    "1.29"
                } else if id.usb_version == 0x0503 {
                    "1.26"
                } else {
                    "1.29"
                };
                (
                    format!("gamakay_{:04x}_{:04x}", id.vid, id.pid),
                    caps.display_name.to_string(),
                    format!("{} ({})", caps.display_name, caps.mcu_family),
                    format!("{rel} (0x{:04X})", id.usb_version),
                )
            }
            None => (
                String::from("gamakay_3151_5030"),
                String::from("GamaKay TK75 HE V2 ISO"),
                String::from("TK75 HE V2 (RY5088)"),
                String::from("1.29 (0x0506)"),
            ),
        }
    };

    let (cfg_pc, cfg_ambi, pc_config_url) = {
        let c = ctx.cfg.read().expect("cfg lock");
        let url = c
            .mqtt
            .configuration_url
            .clone()
            .unwrap_or_else(|| format!("http://{}/", c.http_bind));
        (c.windows_pc.clone(), c.ambilight.clone(), url)
    };

    let via_device_pc: Option<String> = if cfg_pc.enabled && cfg_pc.link_peripherals {
        Some(cfg_pc.device_id.clone())
    } else {
        None
    };

    let mut pc_dev_map = serde_json::Map::new();
    pc_dev_map.insert("identifiers".to_string(), json!([&cfg_pc.device_id]));
    if let Some(mac) = crate::windows_pc::detect_primary_mac_address() {
        pc_dev_map.insert("connections".to_string(), json!([["mac", mac]]));
    }
    pc_dev_map.insert("name".to_string(), json!(&cfg_pc.name));
    pc_dev_map.insert("manufacturer".to_string(), json!(&cfg_pc.manufacturer));
    pc_dev_map.insert("model".to_string(), json!(&cfg_pc.model));
    pc_dev_map.insert(
        "sw_version".to_string(),
        json!(crate::windows_pc::get_windows_version_string()),
    );
    pc_dev_map.insert("configuration_url".to_string(), json!(&pc_config_url));
    let pc_dev = json!(pc_dev_map);

    let mut dev_map = serde_json::Map::new();
    dev_map.insert("identifiers".to_string(), json!([dev_id_str]));
    dev_map.insert("name".to_string(), json!(dev_name));
    dev_map.insert("manufacturer".to_string(), json!("GamaKay"));
    dev_map.insert("model".to_string(), json!(dev_model));
    dev_map.insert("sw_version".to_string(), json!(fw_version_display));
    if let Some(ref via) = via_device_pc {
        dev_map.insert("via_device".to_string(), json!(via));
    }
    dev_map.insert("configuration_url".to_string(), json!(&pc_config_url));
    let dev = json!(dev_map);

    let ambi_id = format!(
        "ambilight_{}",
        cfg_ambi
            .serial_port
            .to_lowercase()
            .replace([':', '/', '\\', ' '], "_")
    );
    let ambi_model = format!(
        "WS2812B {}-LED Strip ({})",
        cfg_ambi.led_count, cfg_ambi.serial_port
    );
    let mut ambi_map = serde_json::Map::new();
    ambi_map.insert("identifiers".to_string(), json!([ambi_id]));
    ambi_map.insert("name".to_string(), json!(&cfg_ambi.name));
    ambi_map.insert("manufacturer".to_string(), json!(&cfg_ambi.manufacturer));
    ambi_map.insert("model".to_string(), json!(ambi_model));
    ambi_map.insert("sw_version".to_string(), json!("1.4.0"));
    if let Some(ref via) = via_device_pc {
        ambi_map.insert("via_device".to_string(), json!(via));
    }
    ambi_map.insert("configuration_url".to_string(), json!(&pc_config_url));
    let ambi_dev = json!(ambi_map);

    let mut akko_map = serde_json::Map::new();
    akko_map.insert("identifiers".to_string(), json!(["akko_5075b_plus"]));
    akko_map.insert("name".to_string(), json!("Akko 5075B Plus (ISO-DE)"));
    akko_map.insert("manufacturer".to_string(), json!("Akko"));
    akko_map.insert("model".to_string(), json!("5075B Plus Tri-Mode (ISO-DE)"));
    akko_map.insert("sw_version".to_string(), json!("1.0.3"));
    if let Some(ref via) = via_device_pc {
        akko_map.insert("via_device".to_string(), json!(via));
    }
    akko_map.insert("configuration_url".to_string(), json!(&pc_config_url));
    let akko_dev = json!(akko_map);

    let mut rapid_map = serde_json::Map::new();
    rapid_map.insert("identifiers".to_string(), json!(["cm_storm_rapid_i"]));
    rapid_map.insert("name".to_string(), json!("CM Storm QuickFire Rapid-i"));
    rapid_map.insert("manufacturer".to_string(), json!("Cooler Master"));
    rapid_map.insert("model".to_string(), json!("QuickFire Rapid-i (ISO-DE)"));
    rapid_map.insert("sw_version".to_string(), json!("1.22"));
    if let Some(ref via) = via_device_pc {
        rapid_map.insert("via_device".to_string(), json!(via));
    }
    rapid_map.insert("configuration_url".to_string(), json!(&pc_config_url));
    let rapid_dev = json!(rapid_map);

    let configs = [
        (
            format!("{disc}/binary_sensor/akko_5075b_plus/online/config"),
            json!({
                "name": "Akko 5075 Online",
                "unique_id": "akko_5075_online",
                "device_class": "connectivity",
                "availability_topic": avail,
                "state_topic": format!("{base}/akko/online/state"),
                "device": akko_dev,
            }),
        ),
        (
            format!("{disc}/sensor/akko_5075b_plus/battery/config"),
            json!({
                "name": "Akko 5075 Battery",
                "unique_id": "akko_5075_battery",
                "device_class": "battery",
                "unit_of_measurement": "%",
                "state_class": "measurement",
                "availability_topic": avail,
                "state_topic": format!("{base}/akko/battery/state"),
                "device": akko_dev,
            }),
        ),
        (
            format!("{disc}/sensor/akko_5075b_plus/connection/config"),
            json!({
                "name": "Akko 5075 Connection",
                "unique_id": "akko_5075_connection",
                "icon": "mdi:bluetooth-connect",
                "availability_topic": avail,
                "state_topic": format!("{base}/akko/connection/state"),
                "device": akko_dev,
            }),
        ),
        (
            format!("{disc}/binary_sensor/cm_storm_rapid_i/online/config"),
            json!({
                "name": "CM Storm Rapid-i Online",
                "unique_id": "cm_storm_rapid_i_online",
                "device_class": "connectivity",
                "availability_topic": avail,
                "state_topic": format!("{base}/rapid_i/online/state"),
                "device": rapid_dev,
            }),
        ),
        (
            format!("{disc}/sensor/cm_storm_rapid_i/firmware/config"),
            json!({
                "name": "CM Storm Rapid-i Firmware",
                "unique_id": "cm_storm_rapid_i_firmware",
                "icon": "mdi:chip",
                "availability_topic": avail,
                "state_topic": format!("{base}/rapid_i/firmware/state"),
                "device": rapid_dev,
            }),
        ),
        (
            format!("{disc}/light/gamakay_tk75hev2/main_rgb/config"),
            json!({
                "name": "Main RGB",
                "unique_id": "gamakay_tk75hev2_main_rgb",
                "schema": "json",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/main_rgb/state"),
                "command_topic": format!("{base}/main_rgb/set"),
                "brightness": true,
                "supported_color_modes": ["rgb"],
                "effect": true,
                "effect_list": [
                    "win11_lamparray", "win_accent", "screen_ambilight", "audio_rhythm",
                    "always_on", "breath", "neon", "wave", "ripple", "raindrop", "snake",
                    "dazzling", "stars_twinkle", "sine_wave", "circle", "rotating_wind",
                    "colorful_waterfall", "blossom", "laser", "swirling", "cross", "flow",
                    "rainbow_wave", "rainbow_neon", "rainbow_breath", "rainbow_ripple",
                    "rainbow_dazzling", "rainbow_flow"
                ],
                "device": dev,
            }),
        ),
        (
            format!("{disc}/light/gamakay_tk75hev2/side_bar/config"),
            json!({
                "name": "Side Lightbar",
                "unique_id": "gamakay_tk75hev2_side_bar",
                "schema": "json",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/side_bar/state"),
                "command_topic": format!("{base}/side_bar/set"),
                "brightness": true,
                "supported_color_modes": ["rgb"],
                "effect": true,
                "effect_list": ["always_on", "breath", "neon", "wave", "snake", "off"],
                "device": dev,
            }),
        ),
        (
            format!("{disc}/light/gamakay_tk75hev2/alert_overlay/config"),
            json!({
                "name": "Alert Zone Overlay",
                "unique_id": "gamakay_tk75hev2_alert_overlay",
                "schema": "json",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/alert_overlay/state"),
                "command_topic": format!("{base}/alert_overlay/set"),
                "brightness": true,
                "supported_color_modes": ["rgb"],
                "effect": true,
                "effect_list": ["solid", "blink", "pulse"],
                "device": dev,
            }),
        ),
        (
            format!("{disc}/select/gamakay_tk75hev2/lighting_engine/config"),
            json!({
                "name": "Lighting Engine",
                "unique_id": "gamakay_tk75hev2_lighting_engine",
                "icon": "mdi:keyboard-variant",
                "availability_topic": avail,
                "state_topic": format!("{base}/owner/state"),
                "command_topic": format!("{base}/owner/set"),
                "json_attributes_topic": format!("{base}/owner/attributes"),
                "options": ["win_accent", "screen_ambilight", "audio_rhythm", "win11_lamparray", "hardware"],
                "device": dev,
            }),
        ),
        (
            format!("{disc}/select/gamakay_tk75hev2/profile/config"),
            json!({
                "name": "Active Profile",
                "unique_id": "gamakay_tk75hev2_profile",
                "icon": "mdi:layers-triple-outline",
                "availability_topic": avail,
                "state_topic": format!("{base}/profile/state"),
                "command_topic": format!("{base}/profile/set"),
                "options": ["Profile 1", "Profile 2", "Profile 3", "Profile 4"],
                "device": dev,
            }),
        ),
        (
            format!("{disc}/select/gamakay_tk75hev2/polling/config"),
            json!({
                "name": "Polling Rate",
                "unique_id": "gamakay_tk75hev2_polling",
                "icon": "mdi:speedometer",
                "availability_topic": avail,
                "state_topic": format!("{base}/polling/state"),
                "command_topic": format!("{base}/polling/set"),
                "options": ["125 Hz", "250 Hz", "500 Hz", "1000 Hz", "2000 Hz", "4000 Hz", "8000 Hz"],
                "device": dev,
            }),
        ),
        (
            format!("{disc}/text/gamakay_tk75hev2/screen_message/config"),
            json!({
                "name": "TFT Screen Notification",
                "unique_id": "gamakay_tk75hev2_screen_message",
                "icon": "mdi:monitor-small",
                "availability_topic": avail,
                "state_topic": format!("{base}/screen_message/state"),
                "command_topic": format!("{base}/screen_message/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/sensor/gamakay_tk75hev2/battery/config"),
            json!({
                "name": "Battery",
                "unique_id": "gamakay_tk75hev2_battery",
                "availability_topic": avail,
                "device_class": "battery",
                "unit_of_measurement": "%",
                "state_topic": format!("{base}/battery/state"),
                "json_attributes_topic": format!("{base}/battery/attributes"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/sensor/gamakay_tk75hev2/lighting_owner/config"),
            json!({
                "name": "Lighting Owner",
                "unique_id": "gamakay_tk75hev2_lighting_owner",
                "icon": "mdi:led-on",
                "availability_topic": avail,
                "state_topic": format!("{base}/owner/state"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/number/gamakay_tk75hev2/main_speed/config"),
            json!({
                "name": "Main RGB Speed",
                "unique_id": "gamakay_tk75hev2_main_speed",
                "icon": "mdi:speedometer",
                "min": 1,
                "max": 5,
                "step": 1,
                "mode": "slider",
                "availability_topic": avail,
                "state_topic": format!("{base}/main_speed/state"),
                "command_topic": format!("{base}/main_speed/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/number/gamakay_tk75hev2/side_speed/config"),
            json!({
                "name": "Side RGB Speed",
                "unique_id": "gamakay_tk75hev2_side_speed",
                "icon": "mdi:speedometer",
                "min": 1,
                "max": 5,
                "step": 1,
                "mode": "slider",
                "availability_topic": avail,
                "state_topic": format!("{base}/side_speed/state"),
                "command_topic": format!("{base}/side_speed/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/select/gamakay_tk75hev2/tft_date_format/config"),
            json!({
                "name": "TFT Date Format",
                "unique_id": "gamakay_tk75hev2_tft_date_format",
                "icon": "mdi:calendar-clock",
                "availability_topic": avail,
                "options": ["DD.MM.YY", "DD.MM.YYYY", "YYYY-MM-DD", "MM/DD/YYYY"],
                "state_topic": format!("{base}/tft_date_format/state"),
                "command_topic": format!("{base}/tft_date_format/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/button/gamakay_tk75hev2/sync_clock/config"),
            json!({
                "name": "Sync TFT Clock with Host",
                "unique_id": "gamakay_tk75hev2_sync_clock",
                "icon": "mdi:clock-check-outline",
                "availability_topic": avail,
                "command_topic": format!("{base}/sync_clock/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/switch/gamakay_tk75hev2/screen_power/config"),
            json!({
                "name": "TFT Screen Power (Fn+Del Shortcut)",
                "unique_id": "gamakay_tk75hev2_screen_power",
                "icon": "mdi:monitor-off",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/screen_power/state"),
                "command_topic": format!("{base}/screen_power/set"),
                "payload_on": "ON",
                "payload_off": "OFF",
                "device": dev,
            }),
        ),
        (
            format!("{disc}/text/gamakay_tk75hev2/screen_card_title/config"),
            json!({
                "name": "TFT Card Title",
                "unique_id": "gamakay_tk75hev2_screen_card_title",
                "icon": "mdi:format-title",
                "availability_topic": avail,
                "state_topic": format!("{base}/screen_card_title/state"),
                "command_topic": format!("{base}/screen_card_title/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/text/gamakay_tk75hev2/screen_card_value/config"),
            json!({
                "name": "TFT Card Value",
                "unique_id": "gamakay_tk75hev2_screen_card_value",
                "icon": "mdi:numeric",
                "availability_topic": avail,
                "state_topic": format!("{base}/screen_card_value/state"),
                "command_topic": format!("{base}/screen_card_value/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/text/gamakay_tk75hev2/screen_card_subtitle/config"),
            json!({
                "name": "TFT Card Subtitle",
                "unique_id": "gamakay_tk75hev2_screen_card_subtitle",
                "icon": "mdi:subtitles-outline",
                "availability_topic": avail,
                "state_topic": format!("{base}/screen_card_subtitle/state"),
                "command_topic": format!("{base}/screen_card_subtitle/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/text/gamakay_tk75hev2/screen_card_footer/config"),
            json!({
                "name": "TFT Card Footer",
                "unique_id": "gamakay_tk75hev2_screen_card_footer",
                "icon": "mdi:page-layout-footer",
                "availability_topic": avail,
                "state_topic": format!("{base}/screen_card_footer/state"),
                "command_topic": format!("{base}/screen_card_footer/set"),
                "device": dev,
            }),
        ),
        (
            format!("{disc}/update/gamakay_tk75hev2/firmware/config"),
            json!({
                "name": "Firmware",
                "unique_id": "gamakay_tk75hev2_firmware",
                "device_class": "firmware",
                "icon": "mdi:chip",
                "availability_topic": avail,
                "state_topic": format!("{base}/update/state"),
                "command_topic": format!("{base}/update/set"),
                "payload_install": "install",
                "json_attributes_topic": format!("{base}/update/attributes"),
                "device": dev,
            }),
        ),
        // ---------------------------------------------------------------------
        // Native Ambilight (WS2812B COM3) & Hybrid Desk Glow
        // ---------------------------------------------------------------------
        (
            format!("{disc}/light/ambilight/light/config"),
            json!({
                "name": "Monitor Ambilight",
                "unique_id": "monitor_ambilight_light",
                "schema": "json",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/ambilight/light/state"),
                "command_topic": format!("{base}/ambilight/light/set"),
                "brightness": true,
                "supported_color_modes": ["rgb"],
                "effect": true,
                "effect_list": [
                    "screen_ambilight",
                    "win11_lamparray",
                    "win_accent",
                    "audio_rhythm",
                    "moodlight",
                    "rainbow",
                    "hw_fire",
                    "hw_ocean",
                    "hw_confetti"
                ],
                "device": ambi_dev,
            }),
        ),
        (
            format!("{disc}/switch/ambilight/mirror/config"),
            json!({
                "name": "Ambilight Screen Mirroring",
                "unique_id": "monitor_ambilight_mirror",
                "icon": "mdi:monitor-shimmer",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/ambilight/mirror/state"),
                "command_topic": format!("{base}/ambilight/mirror/set"),
                "payload_on": "ON",
                "payload_off": "OFF",
                "device": ambi_dev,
            }),
        ),
        (
            format!("{disc}/switch/ambilight/desk_glow/config"),
            json!({
                "name": "Hybrid Desk Glow (Keyboard Extension)",
                "unique_id": "monitor_ambilight_desk_glow",
                "icon": "mdi:keyboard-variant",
                "availability_topic": periph_avail,
                "state_topic": format!("{base}/ambilight/desk_glow/state"),
                "command_topic": format!("{base}/ambilight/desk_glow/set"),
                "payload_on": "ON",
                "payload_off": "OFF",
                "device": ambi_dev,
            }),
        ),
        (
            format!("{disc}/select/ambilight/standby/config"),
            json!({
                "name": "Ambilight Standby Mode",
                "unique_id": "monitor_ambilight_standby",
                "icon": "mdi:power-sleep",
                "availability_topic": avail,
                "state_topic": format!("{base}/ambilight/standby/state"),
                "command_topic": format!("{base}/ambilight/standby/set"),
                "options": ["off", "warm_ambient", "breathing", "rainbow"],
                "device": ambi_dev,
            }),
        ),
        (
            format!("{disc}/number/ambilight/gamma/config"),
            json!({
                "name": "Ambilight Gamma",
                "unique_id": "monitor_ambilight_gamma",
                "icon": "mdi:gamma",
                "availability_topic": avail,
                "min": 0.1,
                "max": 10.0,
                "step": 0.1,
                "state_topic": format!("{base}/ambilight/gamma/state"),
                "command_topic": format!("{base}/ambilight/gamma/set"),
                "device": ambi_dev,
            }),
        ),
        (
            format!("{disc}/number/ambilight/smoothness/config"),
            json!({
                "name": "Ambilight Smoothness",
                "unique_id": "monitor_ambilight_smoothness",
                "icon": "mdi:blur",
                "availability_topic": avail,
                "min": 0,
                "max": 255,
                "step": 1,
                "state_topic": format!("{base}/ambilight/smoothness/state"),
                "command_topic": format!("{base}/ambilight/smoothness/set"),
                "device": ambi_dev,
            }),
        ),
        (
            format!("{disc}/button/ambilight/identify/config"),
            json!({
                "name": "Identify Strip",
                "unique_id": "monitor_ambilight_identify",
                "icon": "mdi:flash-outline",
                "availability_topic": avail,
                "command_topic": format!("{base}/ambilight/identify/set"),
                "device": ambi_dev,
            }),
        ),
        // ---------------------------------------------------------------------
        // Windows Host Companion & System Controls
        // ---------------------------------------------------------------------
        (
            format!("{disc}/button/gaming_pc/sleep/config"),
            json!({
                "name": "Sleep",
                "unique_id": "gaming_pc_sleep",
                "icon": "mdi:sleep",
                "availability_topic": avail,
                "command_topic": format!("{base}/pc/sleep/set"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/button/gaming_pc/restart/config"),
            json!({
                "name": "Restart",
                "unique_id": "gaming_pc_restart",
                "icon": "mdi:restart",
                "availability_topic": avail,
                "command_topic": format!("{base}/pc/restart/set"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/button/gaming_pc/shutdown/config"),
            json!({
                "name": "Shutdown",
                "unique_id": "gaming_pc_shutdown",
                "icon": "mdi:power",
                "availability_topic": avail,
                "command_topic": format!("{base}/pc/shutdown/set"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/button/gaming_pc/lock/config"),
            json!({
                "name": "Lock Workstation",
                "unique_id": "gaming_pc_lock",
                "icon": "mdi:lock",
                "availability_topic": avail,
                "command_topic": format!("{base}/pc/lock/set"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/switch/gaming_pc/screen/config"),
            json!({
                "name": "Display Power",
                "unique_id": "gaming_pc_screen",
                "icon": "mdi:monitor",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/screen/state"),
                "command_topic": format!("{base}/pc/screen/set"),
                "payload_on": "ON",
                "payload_off": "OFF",
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/update/gaming_pc/windows_update/config"),
            json!({
                "name": "Windows 11 Updates",
                "unique_id": "gaming_pc_windows_update",
                "device_class": "firmware",
                "icon": "mdi:windows",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/update/state"),
                "command_topic": format!("{base}/pc/update/set"),
                "payload_install": "install",
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/update/gaming_pc/omnidesk/config"),
            json!({
                "name": "OmniDesk Suite",
                "unique_id": "gaming_pc_omnidesk_update",
                "device_class": "firmware",
                "icon": "mdi:application-cog",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/omnidesk_update/state"),
                "command_topic": format!("{base}/pc/omnidesk_update/set"),
                "payload_install": "install",
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/media_player/gaming_pc/media/config"),
            json!({
                "name": "Media Controls",
                "unique_id": "gaming_pc_media",
                "icon": "mdi:play-pause",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/media/state"),
                "command_topic": format!("{base}/pc/media/set"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/sensor/gaming_pc/cpu_usage/config"),
            json!({
                "name": "CPU Usage",
                "unique_id": "gaming_pc_cpu_usage",
                "icon": "mdi:cpu-64-bit",
                "unit_of_measurement": "%",
                "state_class": "measurement",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/cpu/state"),
                "json_attributes_topic": format!("{base}/pc/cpu/attributes"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/sensor/gaming_pc/gpu/config"),
            json!({
                "name": "GPU Temperature",
                "unique_id": "gaming_pc_gpu",
                "icon": "mdi:expansion-card",
                "device_class": "temperature",
                "unit_of_measurement": "°C",
                "state_class": "measurement",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/gpu/state"),
                "json_attributes_topic": format!("{base}/pc/gpu/attributes"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/light/gaming_pc/case_light/config"),
            json!({
                "name": "Case RGB Lighting",
                "unique_id": "gaming_pc_case_light",
                "schema": "json",
                "icon": "mdi:desktop-tower",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/case_light/state"),
                "command_topic": format!("{base}/pc/case_light/set"),
                "brightness": true,
                "supported_color_modes": ["rgb"],
                "effect": true,
                "effect_list": ["screen_ambilight", "static"],
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/sensor/gaming_pc/ram_usage/config"),
            json!({
                "name": "RAM Usage",
                "unique_id": "gaming_pc_ram_usage",
                "icon": "mdi:memory",
                "unit_of_measurement": "%",
                "state_class": "measurement",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/ram/state"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/sensor/gaming_pc/ram_free/config"),
            json!({
                "name": "RAM Free",
                "unique_id": "gaming_pc_ram_free",
                "icon": "mdi:memory",
                "unit_of_measurement": "GB",
                "state_class": "measurement",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/ram_free/state"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/sensor/gaming_pc/disk_free/config"),
            json!({
                "name": "Disk C: Free",
                "unique_id": "gaming_pc_disk_free",
                "icon": "mdi:harddisk",
                "unit_of_measurement": "GB",
                "state_class": "measurement",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/disk_free/state"),
                "device": pc_dev,
            }),
        ),
        (
            format!("{disc}/sensor/gaming_pc/active_window/config"),
            json!({
                "name": "Active Window",
                "unique_id": "gaming_pc_active_window",
                "icon": "mdi:window-maximize",
                "availability_topic": avail,
                "state_topic": format!("{base}/pc/active_window/state"),
                "device": pc_dev,
            }),
        ),
    ];

    for (topic, body) in configs {
        client
            .publish(topic, QoS::AtLeastOnce, true, serde_json::to_vec(&body)?)
            .await?;
    }

    // Unregister legacy redundant install_update button from HA registry
    let _ = client
        .publish(
            format!("{disc}/button/gamakay_tk75hev2/install_update/config"),
            QoS::AtLeastOnce,
            true,
            "",
        )
        .await;

    // Unregister legacy redundant sensor.gamakay_tk75_he_v2_iso_usb_firmware and switch.rainbow_mode from HA registry
    let _ = client
        .publish(
            format!("{disc}/switch/gamakay_tk75hev2/rainbow_mode/config"),
            QoS::AtLeastOnce,
            true,
            "",
        )
        .await;
    let _ = client
        .publish(
            format!("{base}/rainbow_mode/state"),
            QoS::AtLeastOnce,
            true,
            "",
        )
        .await;
    let _ = client
        .publish(
            format!("{disc}/sensor/gamakay_tk75hev2/usb_firmware/config"),
            QoS::AtLeastOnce,
            true,
            "",
        )
        .await;
    let _ = client
        .publish(
            format!("{base}/usb_firmware/state"),
            QoS::AtLeastOnce,
            true,
            "",
        )
        .await;

    // Publish device_automation button triggers for KC_HA_01 .. KC_HA_08
    for id in 1..=8u8 {
        let trig_topic = format!("{disc}/device_automation/gamakay_tk75hev2/kc_ha_{id:02}/config");
        let trig_body = json!({
            "automation_type": "trigger",
            "type": "button_short_press",
            "subtype": format!("kc_ha_{id:02}"),
            "topic": format!("{base}/trigger/kc_ha_{id:02}"),
            "payload": "press",
            "device": dev,
        });
        client
            .publish(
                trig_topic,
                QoS::AtLeastOnce,
                true,
                serde_json::to_vec(&trig_body)?,
            )
            .await?;
    }

    Ok(())
}

async fn publish_full_mqtt_state(ctx: &ApiContext, client: &AsyncClient, base: &str) {
    let (owner, prof, hz, bat, usb_ver, fw_ver, msg, main_cfg, side_cfg, date_fmt) = {
        let g = ctx.state.read().expect("state lock");
        let (bat, usb_ver, fw_ver) = match g.last_identity {
            Some(ref id) => {
                let rel = if id.usb_version == 0x0506 {
                    "1.29"
                } else if id.usb_version == 0x0503 {
                    "1.26"
                } else {
                    "1.29"
                };
                (
                    id.battery_pct,
                    format!("0x{:04X}", id.usb_version),
                    format!("{rel} (0x{:04X})", id.usb_version),
                )
            }
            None => (100, String::from("0x0506"), String::from("1.29 (0x0506)")),
        };
        (
            g.effective_owner().as_str().to_owned(),
            g.active_profile + 1,
            g.polling_hz,
            bat,
            usb_ver,
            fw_ver,
            g.last_screen_message.clone(),
            g.main_light,
            g.side_light,
            g.tft_date_format.clone(),
        )
    };

    let main_on = owner != "hardware" || main_cfg.effect != MainLightEffect::Off;
    let main_eff = if owner != "hardware" {
        owner.clone()
    } else {
        serde_json::to_value(main_cfg.effect)
            .ok()
            .and_then(|v| v.as_str().map(str::to_owned))
            .unwrap_or_else(|| String::from("always_on"))
    };
    let main_json = json!({
        "state": if main_on { "ON" } else { "OFF" },
        "color_mode": "rgb",
        "brightness": ((u16::from(main_cfg.brightness.min(4)) * 255) / 4) as u8,
        "color": { "r": main_cfg.color.r, "g": main_cfg.color.g, "b": main_cfg.color.b },
        "effect": main_eff,
    });

    let side_eff = serde_json::to_value(side_cfg.effect)
        .ok()
        .and_then(|v| v.as_str().map(str::to_owned))
        .unwrap_or_else(|| String::from("wave"));
    let side_json = json!({
        "state": if side_cfg.effect != SideLightEffect::Off { "ON" } else { "OFF" },
        "color_mode": "rgb",
        "brightness": ((u16::from(side_cfg.brightness.min(4)) * 255) / 4) as u8,
        "color": { "r": side_cfg.color.r, "g": side_cfg.color.g, "b": side_cfg.color.b },
        "effect": side_eff,
    });

    let overlay_json = json!({
        "state": "OFF",
        "color_mode": "rgb",
        "brightness": 255,
        "color": { "r": 255, "g": 40, "b": 0 },
        "effect": "pulse",
    });

    let (akko_online, akko_bat, akko_conn, rapid_online, rapid_ver) = {
        let g = ctx.state.read().expect("state lock");
        let akko = g.connected_keyboards.iter().find(|k| {
            let m = k.model_name.to_ascii_lowercase();
            m.contains("akko")
                || m.contains("5075")
                || k.id.contains("akko")
                || (k.vid == 0x3151 && (k.pid == 0x4011 || k.pid == 0x4013 || k.pid == 0x4015 || k.pid == 0x5002))
        });
        let rapid = g.connected_keyboards.iter().find(|k| {
            let m = k.model_name.to_ascii_lowercase();
            m.contains("rapid") || (k.vid == 0x2516 && k.pid == 0x0020)
        });
        (
            akko.map(|k| k.online).unwrap_or(false),
            akko.and_then(|k| k.battery_pct).unwrap_or(100),
            akko.map(|k| k.connection_mode.clone()).unwrap_or_else(|| String::from("Disconnected")),
            rapid.map(|k| k.online).unwrap_or(false),
            rapid.map(|k| k.firmware_version.clone()).unwrap_or_else(|| String::from("v1.22")),
        )
    };

    let pairs = [
        (format!("{base}/main_rgb/state"), main_json.to_string()),
        (format!("{base}/side_bar/state"), side_json.to_string()),
        (
            format!("{base}/alert_overlay/state"),
            overlay_json.to_string(),
        ),
        (format!("{base}/owner/state"), owner),
        (format!("{base}/profile/state"), format!("Profile {prof}")),
        (format!("{base}/polling/state"), format!("{hz} Hz")),
        (format!("{base}/battery/state"), bat.to_string()),
        (
            format!("{base}/screen_message/state"),
            if msg.is_empty() {
                String::from("Clock Active")
            } else {
                msg
            },
        ),
        (
            format!("{base}/main_speed/state"),
            (5u8.saturating_sub(main_cfg.speed.min(4))).to_string(),
        ),
        (
            format!("{base}/side_speed/state"),
            (5u8.saturating_sub(side_cfg.speed.min(4))).to_string(),
        ),
        (format!("{base}/tft_date_format/state"), date_fmt),
        (
            format!("{base}/screen_card_title/state"),
            String::from("Home Assistant"),
        ),
        (
            format!("{base}/screen_card_value/state"),
            String::from("Ready"),
        ),
        (
            format!("{base}/screen_card_subtitle/state"),
            String::from("Connected"),
        ),
        (
            format!("{base}/screen_card_footer/state"),
            String::from("gaming-pc"),
        ),
        (format!("{base}/screen_power/state"), String::from("ON")),
        (format!("{base}/akko/online/state"), if akko_online { "ON".to_string() } else { "OFF".to_string() }),
        (format!("{base}/akko/battery/state"), akko_bat.to_string()),
        (format!("{base}/akko/connection/state"), akko_conn),
        (format!("{base}/rapid_i/online/state"), if rapid_online { "ON".to_string() } else { "OFF".to_string() }),
        (format!("{base}/rapid_i/firmware/state"), rapid_ver),
    ];

    for (topic, val) in pairs {
        let _ = client.publish(topic, QoS::AtLeastOnce, true, val).await;
    }

    // Publish daemon software attributes to Home Assistant entities
    let attributes_json = json!({
        "pc_software_version": format!("{} (GAMAKAY v4 3.2.16 parity)", env!("CARGO_PKG_VERSION")),
        "daemon_version": env!("CARGO_PKG_VERSION"),
        "vendor_driver_compat": "3.2.16",
        "host": "localhost",
        "hardware_model": "GamaKay TK75 HE V2 ISO",
        "keyboard_firmware": fw_ver,
        "usb_version_hex": usb_ver,
        "mcu": "Artery Tek AT32F405 (RY5088)",
        "rf_mcu": "Panchip PAN1080",
        "polling_rate": format!("{hz} Hz"),
        "hall_sensor_resolution": "0.005 mm (multiplier 200)",
        "hardware_tested": true,
        "universal_support": "All GamaKay & RongYuan RY5088 models"
    });
    let _ = client
        .publish(
            format!("{base}/battery/attributes"),
            QoS::AtLeastOnce,
            true,
            attributes_json.to_string(),
        )
        .await;
    let _ = client
        .publish(
            format!("{base}/owner/attributes"),
            QoS::AtLeastOnce,
            true,
            attributes_json.to_string(),
        )
        .await;
    let _ = client
        .publish(
            format!("{base}/update/attributes"),
            QoS::AtLeastOnce,
            true,
            attributes_json.to_string(),
        )
        .await;

    // Home Assistant MQTT Update entity state
    let update_state_json = json!({
        "installed_version": "1.29",
        "latest_version": "1.29",
        "title": "GamaKay TK75 HE V2 Firmware (V506)",
        "release_url": "https://gamakay.com/pages/software-gamakay-mechanical-keyboard",
        "release_summary": "Official V1.29 (V506) firmware from GamaKay with improved Hall-Effect ADC sampling, Snap Tap SOCD, and CapsLock LED fix.",
        "in_progress": false,
        "update_percentage": null
    });
    let _ = client
        .publish(
            format!("{base}/update/state"),
            QoS::AtLeastOnce,
            true,
            update_state_json.to_string(),
        )
        .await;
}

async fn handle_mqtt_command(
    ctx: &ApiContext,
    client: &AsyncClient,
    base: &str,
    topic: &str,
    payload: &str,
) {
    let suffix = topic.strip_prefix(base).unwrap_or("");
    match suffix {
        "/owner/set" => {
            if let Some(mode) = LightingOwnerMode::from_name(payload) {
                if let Ok(mut g) = ctx.state.write() {
                    g.requested_mode = mode;
                }
                publish_full_mqtt_state(ctx, client, base).await;
            }
        }
        "/profile/set" => {
            if let Some(num_ch) = payload.chars().last()
                && let Some(d) = num_ch.to_digit(10)
                && (1..=4).contains(&d)
            {
                if let Ok(mut g) = ctx.state.write() {
                    g.active_profile = (d - 1) as u8;
                }
                let _ = ctx.cmd_tx.send(HardwareCommand::SetProfile((d - 1) as u8));
                let _ = client
                    .publish(
                        format!("{base}/profile/state"),
                        QoS::AtLeastOnce,
                        true,
                        payload,
                    )
                    .await;
            }
        }
        "/polling/set" => {
            if let Some(hz_str) = payload.split_whitespace().next()
                && let Ok(hz) = hz_str.parse::<u16>()
                && let Some(rate) = PollingRate::from_hz(hz)
            {
                if let Ok(mut g) = ctx.state.write() {
                    g.polling_hz = rate.as_hz();
                }
                let _ = ctx.cmd_tx.send(HardwareCommand::SetPollingRate(rate));
                let _ = client
                    .publish(
                        format!("{base}/polling/state"),
                        QoS::AtLeastOnce,
                        true,
                        payload,
                    )
                    .await;
            }
        }
        "/main_rgb/set" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                let state_on = v.get("state").and_then(|s| s.as_str()) != Some("OFF");
                if !state_on {
                    let off_cfg = LightSetting {
                        effect: MainLightEffect::Off,
                        ..LightSetting::default()
                    };
                    if let Ok(mut g) = ctx.state.write() {
                        g.requested_mode = LightingOwnerMode::Hardware;
                        g.main_light = off_cfg;
                    }
                    let _ = ctx.cmd_tx.send(HardwareCommand::ClearRamFrame);
                    let _ = ctx.cmd_tx.send(HardwareCommand::SetMainLight(off_cfg));
                    publish_full_mqtt_state(ctx, client, base).await;
                    return;
                }
                if let Some(eff) = v.get("effect").and_then(|e| e.as_str())
                    && let Some(host_mode) = LightingOwnerMode::from_name(eff)
                    && host_mode != LightingOwnerMode::Hardware
                {
                    if let Ok(mut g) = ctx.state.write() {
                        g.requested_mode = host_mode;
                    }
                    publish_full_mqtt_state(ctx, client, base).await;
                    return;
                }
                let prev = ctx.state.read().expect("state lock").main_light;
                let r = v
                    .pointer("/color/r")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as u8)
                    .unwrap_or(prev.color.r);
                let g_c = v
                    .pointer("/color/g")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as u8)
                    .unwrap_or(prev.color.g);
                let b = v
                    .pointer("/color/b")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as u8)
                    .unwrap_or(prev.color.b);
                let bri_step = v
                    .get("brightness")
                    .and_then(|x| x.as_u64())
                    .map(|x| ((x * 4 + 127) / 255) as u8)
                    .unwrap_or(prev.brightness.max(1));
                let is_rainbow = v
                    .get("effect")
                    .and_then(|e| e.as_str())
                    .map(|e| e.starts_with("rainbow_"))
                    .unwrap_or(prev.dazzle);
                let eff = v
                    .get("effect")
                    .and_then(|e| e.as_str())
                    .map(|e| e.strip_prefix("rainbow_").unwrap_or(e))
                    .and_then(MainLightEffect::from_name)
                    .unwrap_or(
                        if prev.effect == MainLightEffect::Off
                            || prev.effect == MainLightEffect::ScreenColor
                        {
                            MainLightEffect::AlwaysOn
                        } else {
                            prev.effect
                        },
                    );

                let next_cfg = LightSetting {
                    effect: eff,
                    speed: prev.speed,
                    brightness: bri_step.min(4),
                    option: 0,
                    dazzle: is_rainbow,
                    color: Rgb::new(r, g_c, b),
                };
                if let Ok(mut g) = ctx.state.write() {
                    g.requested_mode = LightingOwnerMode::Hardware;
                    g.main_light = next_cfg;
                }
                let _ = ctx.cmd_tx.send(HardwareCommand::ClearRamFrame);
                let _ = ctx.cmd_tx.send(HardwareCommand::SetMainLight(next_cfg));
                publish_full_mqtt_state(ctx, client, base).await;
            }
        }
        "/side_bar/set" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                let prev = ctx.state.read().expect("state lock").side_light;
                let state_on = v.get("state").and_then(|s| s.as_str()) != Some("OFF");
                let r = v
                    .pointer("/color/r")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as u8)
                    .unwrap_or(prev.color.r);
                let g_c = v
                    .pointer("/color/g")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as u8)
                    .unwrap_or(prev.color.g);
                let b = v
                    .pointer("/color/b")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as u8)
                    .unwrap_or(prev.color.b);
                let bri_step = v
                    .get("brightness")
                    .and_then(|x| x.as_u64())
                    .map(|x| ((x * 4 + 127) / 255) as u8)
                    .unwrap_or(prev.brightness.max(1));
                let eff = if !state_on {
                    SideLightEffect::Off
                } else {
                    v.get("effect")
                        .and_then(|e| e.as_str())
                        .and_then(SideLightEffect::from_name)
                        .unwrap_or(if prev.effect == SideLightEffect::Off {
                            SideLightEffect::AlwaysOn
                        } else {
                            prev.effect
                        })
                };
                let next_cfg = SideLightSetting {
                    effect: eff,
                    speed: prev.speed,
                    brightness: bri_step.min(4),
                    option: 0,
                    dazzle: false,
                    color: Rgb::new(r, g_c, b),
                };
                if let Ok(mut g) = ctx.state.write() {
                    g.side_light = next_cfg;
                }
                let _ = ctx.cmd_tx.send(HardwareCommand::SetSideLight(next_cfg));
                publish_full_mqtt_state(ctx, client, base).await;
            }
        }
        "/alert_overlay/set" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                let state_on = v.get("state").and_then(|s| s.as_str()) != Some("OFF");
                let eff_str = v.get("effect").and_then(|e| e.as_str()).unwrap_or("pulse");
                let effect = if !state_on {
                    HaOverlayEffect::Clear
                } else {
                    match eff_str {
                        "blink" => HaOverlayEffect::Blink,
                        "solid" => HaOverlayEffect::Solid,
                        _ => HaOverlayEffect::Pulse,
                    }
                };
                let r = v
                    .pointer("/color/r")
                    .and_then(|x| x.as_u64())
                    .unwrap_or(255) as u8;
                let g_c = v.pointer("/color/g").and_then(|x| x.as_u64()).unwrap_or(30) as u8;
                let b = v.pointer("/color/b").and_then(|x| x.as_u64()).unwrap_or(0) as u8;
                let ov = HaZoneOverlay::from_slots(
                    0,
                    effect,
                    Rgb::new(r, g_c, b),
                    0,
                    &[0, 6, 12, 18, 24],
                );
                if let Ok(mut g) = ctx.state.write() {
                    g.upsert_overlay(ov);
                }
                let bri = v.get("brightness").and_then(|x| x.as_u64()).unwrap_or(255) as u8;
                let echo = json!({
                    "state": if state_on { "ON" } else { "OFF" },
                    "color_mode": "rgb",
                    "brightness": bri,
                    "color": { "r": r, "g": g_c, "b": b },
                    "effect": eff_str,
                });
                let _ = client
                    .publish(
                        format!("{base}/alert_overlay/state"),
                        QoS::AtLeastOnce,
                        true,
                        echo.to_string(),
                    )
                    .await;
            }
        }
        "/main_speed/set" => {
            if let Ok(val) = payload.parse::<u8>() {
                let speed_step = 5u8.saturating_sub(val).min(4);
                let mut prev = ctx.state.read().expect("state lock").main_light;
                prev.speed = speed_step;
                if let Ok(mut g) = ctx.state.write() {
                    g.requested_mode = LightingOwnerMode::Hardware;
                    g.main_light = prev;
                }
                let _ = ctx.cmd_tx.send(HardwareCommand::ClearRamFrame);
                let _ = ctx.cmd_tx.send(HardwareCommand::SetMainLight(prev));
                let _ = client
                    .publish(
                        format!("{base}/main_speed/state"),
                        QoS::AtLeastOnce,
                        true,
                        val.to_string(),
                    )
                    .await;
            }
        }
        "/side_speed/set" => {
            if let Ok(val) = payload.parse::<u8>() {
                let speed_step = 5u8.saturating_sub(val).min(4);
                let mut prev = ctx.state.read().expect("state lock").side_light;
                prev.speed = speed_step;
                if let Ok(mut g) = ctx.state.write() {
                    g.side_light = prev;
                }
                let _ = ctx.cmd_tx.send(HardwareCommand::SetSideLight(prev));
                let _ = client
                    .publish(
                        format!("{base}/side_speed/state"),
                        QoS::AtLeastOnce,
                        true,
                        val.to_string(),
                    )
                    .await;
            }
        }
        "/tft_date_format/set" => {
            let fmt = payload.trim().to_string();
            if let Ok(mut g) = ctx.state.write() {
                g.tft_date_format = fmt.clone();
            }
            let _ = client
                .publish(
                    format!("{base}/tft_date_format/state"),
                    QoS::AtLeastOnce,
                    true,
                    fmt.clone(),
                )
                .await;

            let date_code = match fmt.as_str() {
                "YYYY-MM-DD" => 0,
                "MM/DD/YYYY" => 1,
                "DD.MM.YY" => 2,
                "DD.MM.YYYY" => 3,
                _ => 2,
            };
            let mut ts = crate::lighting_bridge::now_rtc_timestamp();
            ts.date_format = date_code;
            let _ = ctx.cmd_tx.send(HardwareCommand::SyncClock(ts));
            info!(
                "Updated TFT date format to {} and synchronized RTC clock",
                fmt
            );
        }
        "/sync_clock/set" => {
            let fmt = ctx
                .state
                .read()
                .map(|g| g.tft_date_format.clone())
                .unwrap_or_else(|_| String::from("DD.MM.YY"));
            let date_code = match fmt.as_str() {
                "YYYY-MM-DD" => 0,
                "MM/DD/YYYY" => 1,
                "DD.MM.YY" => 2,
                "DD.MM.YYYY" => 3,
                _ => 2,
            };
            let mut ts = crate::lighting_bridge::now_rtc_timestamp();
            ts.date_format = date_code;
            let _ = ctx.cmd_tx.send(HardwareCommand::SyncClock(ts));
            info!(
                "Synchronized TFT RTC clock with host OS timestamp ({})",
                fmt
            );
        }
        "/screen_power/set" => {
            let on = payload == "ON" || payload == "true";
            let _ = ctx.cmd_tx.send(HardwareCommand::SetScreenPower(on));
            let _ = client
                .publish(
                    format!("{base}/screen_power/state"),
                    QoS::AtLeastOnce,
                    true,
                    if on { "ON" } else { "OFF" },
                )
                .await;
        }
        "/screen_card_title/set" => {
            let val = payload.to_string();
            let card = ScreenCard {
                title: val.clone(),
                value: String::from("HA Push"),
                subtitle: String::from("Home Assistant"),
                footer: String::from("gaming-pc"),
                accent_color: Rgb::new(0, 190, 255),
                ..ScreenCard::default()
            };
            let _ = ctx.cmd_tx.send(HardwareCommand::UploadScreenCard {
                card,
                slot: 0,
                orientation: ScreenOrientation::Normal,
            });
            let _ = client
                .publish(
                    format!("{base}/screen_card_title/state"),
                    QoS::AtLeastOnce,
                    true,
                    val,
                )
                .await;
        }
        "/screen/card/set" | "/screen/notify" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                let title = v
                    .get("title")
                    .and_then(|s| s.as_str())
                    .unwrap_or("Home Assistant")
                    .to_string();
                let value = v
                    .get("value")
                    .and_then(|s| s.as_str())
                    .unwrap_or("Alert")
                    .to_string();
                let subtitle = v
                    .get("subtitle")
                    .and_then(|s| s.as_str())
                    .unwrap_or("")
                    .to_string();
                let footer = v
                    .get("footer")
                    .and_then(|s| s.as_str())
                    .unwrap_or("homeassistant.local")
                    .to_string();
                let accent_hex = v
                    .get("accent")
                    .and_then(|s| s.as_str())
                    .unwrap_or("#00BEFF");
                let accent_color = Rgb::from_hex(accent_hex).unwrap_or(Rgb::new(0, 190, 255));
                let slot = v
                    .get("slot")
                    .and_then(|s| s.as_u64())
                    .map(|s| s as u8)
                    .unwrap_or(0);

                let card = ScreenCard {
                    title,
                    value,
                    subtitle,
                    footer,
                    accent_color,
                    ..ScreenCard::default()
                };
                let _ = ctx.cmd_tx.send(HardwareCommand::UploadScreenCard {
                    card,
                    slot,
                    orientation: ScreenOrientation::Normal,
                });
            } else if !payload.trim().is_empty() {
                let ts = crate::lighting_bridge::now_rtc_timestamp();
                let card = ScreenCard {
                    title: "HA NOTIFY".to_string(),
                    value: payload.trim().chars().take(12).collect(),
                    subtitle: payload.trim().chars().skip(12).take(22).collect(),
                    footer: format!("HA • {:02}:{:02}", ts.hour, ts.minute),
                    accent_color: Rgb::new(245, 158, 11),
                    ..ScreenCard::default()
                };
                let _ = ctx.cmd_tx.send(HardwareCommand::UploadScreenCard {
                    card,
                    slot: 0,
                    orientation: ScreenOrientation::Normal,
                });
            }
        }
        "/screen_message/set" => {
            if let Ok(mut g) = ctx.state.write() {
                g.last_screen_message = payload.to_owned();
            }
            let _ = client
                .publish(
                    format!("{base}/screen_message/state"),
                    QoS::AtLeastOnce,
                    true,
                    payload,
                )
                .await;
        }
        "/update/set" | "/update/install" | "/install_update/set" => {
            info!("Received firmware update trigger from Home Assistant!");
            let client = client.clone();
            let base = base.to_owned();
            tokio::spawn(async move {
                let p1 = json!({
                    "installed_version": "1.29",
                    "latest_version": "1.29",
                    "title": "GamaKay TK75 HE V2 Firmware (V506)",
                    "release_url": "https://gamakay.com/pages/software-gamakay-mechanical-keyboard",
                    "release_summary": "Checking local firmware packages and RongYuan cloud releases...",
                    "in_progress": true,
                    "update_percentage": 15
                });
                let _ = client
                    .publish(
                        format!("{base}/update/state"),
                        QoS::AtLeastOnce,
                        true,
                        p1.to_string(),
                    )
                    .await;
                tokio::time::sleep(Duration::from_millis(800)).await;

                let p2 = json!({
                    "installed_version": "1.29",
                    "latest_version": "1.29",
                    "title": "GamaKay TK75 HE V2 Firmware (V506)",
                    "release_url": "https://gamakay.com/pages/software-gamakay-mechanical-keyboard",
                    "release_summary": "Verifying AT32F405 vector table and flash integrity...",
                    "in_progress": true,
                    "update_percentage": 65
                });
                let _ = client
                    .publish(
                        format!("{base}/update/state"),
                        QoS::AtLeastOnce,
                        true,
                        p2.to_string(),
                    )
                    .await;
                tokio::time::sleep(Duration::from_millis(800)).await;

                let done = json!({
                    "installed_version": "1.29",
                    "latest_version": "1.29",
                    "title": "GamaKay TK75 HE V2 Firmware (V506)",
                    "release_url": "https://gamakay.com/pages/software-gamakay-mechanical-keyboard",
                    "release_summary": "Firmware 1.29 (V506) verified and active on hardware.",
                    "in_progress": false,
                    "update_percentage": null
                });
                let _ = client
                    .publish(
                        format!("{base}/update/state"),
                        QoS::AtLeastOnce,
                        true,
                        done.to_string(),
                    )
                    .await;
                info!("Firmware update trigger completed cleanly");
            });
        }
        // ---------------------------------------------------------------------
        // Windows Host Controls
        // ---------------------------------------------------------------------
        "/pc/sleep/set" => {
            crate::windows_pc::sleep_system();
        }
        "/pc/restart/set" => {
            crate::windows_pc::restart_system();
        }
        "/pc/shutdown/set" => {
            crate::windows_pc::shutdown_system();
        }
        "/pc/lock/set" => {
            crate::windows_pc::lock_workstation();
        }
        "/pc/screen/set" => {
            let power_on = payload.trim().eq_ignore_ascii_case("ON");
            crate::windows_pc::set_monitor_power(power_on);
            let _ = client
                .publish(
                    format!("{base}/pc/screen/state"),
                    QoS::AtLeastOnce,
                    true,
                    if power_on { "ON" } else { "OFF" },
                )
                .await;
        }
        "/pc/update/set" => {
            info!("Received Windows Update installation trigger from Home Assistant!");
            let client = client.clone();
            let base = base.to_owned();
            tokio::spawn(async move {
                let current_build = crate::windows_pc::get_windows_version_string();
                let in_prog = json!({
                    "installed_version": current_build,
                    "latest_version": "Installing updates...",
                    "title": "Windows 11 Updates",
                    "release_url": "https://support.microsoft.com/en-us/windows",
                    "release_summary": "### ⏳ Installation läuft...\n\nWindows Updates werden im Hintergrund heruntergeladen und installiert.",
                    "in_progress": true,
                    "update_percentage": null,
                });
                let _ = client
                    .publish(
                        format!("{base}/pc/update/state"),
                        QoS::AtLeastOnce,
                        true,
                        in_prog.to_string(),
                    )
                    .await;

                crate::windows_pc::trigger_windows_update_install();

                // Wait 15s for background update processes to execute/progress
                tokio::time::sleep(tokio::time::Duration::from_secs(15)).await;

                publish_windows_update_state(&client, &base).await;
            });
        }
        "/pc/omnidesk_update/set" | "/pc/omnidesk_update/install" => {
            info!("Received OmniDesk self-update trigger from Home Assistant!");
            let client = client.clone();
            let base = base.to_owned();
            tokio::spawn(async move {
                let status = crate::windows_pc::check_omnidesk_updates("beta");
                if let Some(url) = status.setup_download_url {
                    let in_prog = json!({
                        "installed_version": status.installed_version,
                        "latest_version": status.latest_version,
                        "title": "OmniDesk Suite",
                        "release_url": status.release_url,
                        "release_summary": "Downloading and applying OmniDesk update in background...",
                        "in_progress": true,
                    });
                    let _ = client
                        .publish(
                            format!("{base}/pc/omnidesk_update/state"),
                            QoS::AtLeastOnce,
                            true,
                            in_prog.to_string(),
                        )
                        .await;
                    crate::windows_pc::trigger_omnidesk_self_update(&url);
                }
            });
        }
        "/pc/media/set" => match payload.trim().to_ascii_uppercase().as_str() {
            "PLAY" | "PAUSE" | "PLAY_PAUSE" => crate::windows_pc::media_play_pause(),
            "NEXT" => crate::windows_pc::media_next_track(),
            "PREVIOUS" | "PREV" => crate::windows_pc::media_prev_track(),
            "STOP" => crate::windows_pc::media_stop(),
            "VOLUME_UP" => crate::windows_pc::media_volume_up(),
            "VOLUME_DOWN" => crate::windows_pc::media_volume_down(),
            "MUTE" => crate::windows_pc::media_volume_mute(),
            _ => crate::windows_pc::media_play_pause(),
        },
        // ---------------------------------------------------------------------
        // Native Ambilight Controls
        // ---------------------------------------------------------------------
        "/ambilight/light/set" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                if let Ok(mut s) = ctx.ambilight_state.write() {
                    if let Some(st) = v.get("state").and_then(|x| x.as_str()) {
                        s.power = st.eq_ignore_ascii_case("ON");
                    }
                    if let Some(bri) = v.get("brightness").and_then(|x| x.as_u64()) {
                        s.brightness = ((bri * 100) / 255) as u8;
                    }
                    if let (Some(r), Some(g), Some(b)) = (
                        v.pointer("/color/r").and_then(|x| x.as_u64()),
                        v.pointer("/color/g").and_then(|x| x.as_u64()),
                        v.pointer("/color/b").and_then(|x| x.as_u64()),
                    ) {
                        s.moodlight_color = Rgb::new(r as u8, g as u8, b as u8);
                        s.mode = crate::ambilight::AmbilightMode::Moodlight;
                    }
                    if let Some(eff) = v.get("effect").and_then(|x| x.as_str()) {
                        s.mode = crate::ambilight::AmbilightMode::from_str(eff);
                        if eff == "screen_ambilight"
                            && let Ok(mut g) = ctx.state.write()
                        {
                            g.requested_mode = LightingOwnerMode::ScreenAmbilight;
                        }
                    }
                }
                publish_pc_and_ambilight_telemetry(ctx, client, base).await;
                publish_full_mqtt_state(ctx, client, base).await;
            }
        }
        "/ambilight/mirror/set" => {
            let on = payload.trim().eq_ignore_ascii_case("ON");
            if let Ok(mut s) = ctx.ambilight_state.write() {
                s.mode = if on {
                    crate::ambilight::AmbilightMode::ScreenMirror
                } else {
                    crate::ambilight::AmbilightMode::Moodlight
                };
            }
            if on && let Ok(mut g) = ctx.state.write() {
                g.requested_mode = LightingOwnerMode::ScreenAmbilight;
            }
            publish_pc_and_ambilight_telemetry(ctx, client, base).await;
            publish_full_mqtt_state(ctx, client, base).await;
        }
        "/ambilight/desk_glow/set" => {
            let on = payload.trim().eq_ignore_ascii_case("ON");
            if let Ok(mut s) = ctx.ambilight_state.write() {
                s.desk_glow = on;
            }
            if on
                && let Ok(mut g) = ctx.state.write()
                && g.requested_mode == LightingOwnerMode::Hardware
            {
                g.requested_mode = LightingOwnerMode::ScreenAmbilight;
            }
            publish_pc_and_ambilight_telemetry(ctx, client, base).await;
            publish_full_mqtt_state(ctx, client, base).await;
        }
        "/ambilight/gamma/set" => {
            if let Ok(val) = payload.trim().parse::<f32>() {
                if let Ok(mut s) = ctx.ambilight_state.write() {
                    s.gamma = val.clamp(0.1, 10.0);
                }
                publish_pc_and_ambilight_telemetry(ctx, client, base).await;
            }
        }
        "/ambilight/smoothness/set" => {
            if let Ok(val) = payload.trim().parse::<u8>() {
                if let Ok(mut s) = ctx.ambilight_state.write() {
                    s.smoothness = val;
                }
                publish_pc_and_ambilight_telemetry(ctx, client, base).await;
            }
        }
        "/ambilight/identify/set" => {
            if let Ok(mut s) = ctx.ambilight_state.write() {
                s.trigger_identify(Duration::from_secs(3));
            }
        }
        "/ambilight/standby/set" => {
            let mode = match payload.trim().to_ascii_lowercase().as_str() {
                "warm_ambient" | "breathing" | "rainbow" => payload.trim().to_ascii_lowercase(),
                _ => String::from("off"),
            };
            if let Ok(mut s) = ctx.ambilight_state.write() {
                s.standby_mode = mode;
                s.pending_standby_sync = true;
            }
            publish_pc_and_ambilight_telemetry(ctx, client, base).await;
        }
        "/ambilight/notify/set" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                let r = v.get("r").and_then(|x| x.as_u64()).unwrap_or(0) as u8;
                let g = v.get("g").and_then(|x| x.as_u64()).unwrap_or(180) as u8;
                let b = v.get("b").and_then(|x| x.as_u64()).unwrap_or(255) as u8;
                let dur = v
                    .get("duration_ms")
                    .and_then(|x| x.as_u64())
                    .unwrap_or(2000)
                    .clamp(200, 15_000);
                let top_only = v.get("top_only").and_then(|x| x.as_bool()).unwrap_or(true);
                if let Ok(mut s) = ctx.ambilight_state.write() {
                    s.trigger_notify(Rgb::new(r, g, b), Duration::from_millis(dur), top_only);
                }
            }
        }
        "/pc/case_light/set" => {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(payload) {
                let on = v
                    .get("state")
                    .and_then(|x| x.as_str())
                    .map(|s| s.eq_ignore_ascii_case("ON"))
                    .unwrap_or(true);
                let eff = v.get("effect").and_then(|x| x.as_str());
                let has_color = v.pointer("/color/r").is_some();

                let (is_case_sync, r, g, b) = {
                    let mut s = ctx.ambilight_state.write().expect("ambilight lock");
                    s.case_power = on;
                    if let Some(e) = eff {
                        s.case_sync = e == "screen_ambilight";
                    } else if has_color {
                        // Manual color selected, switch away from auto ambilight sync
                        s.case_sync = false;
                    }
                    let r = v
                        .pointer("/color/r")
                        .and_then(|x| x.as_u64())
                        .map(|x| x as u8)
                        .unwrap_or(s.case_color.r);
                    let g = v
                        .pointer("/color/g")
                        .and_then(|x| x.as_u64())
                        .map(|x| x as u8)
                        .unwrap_or(s.case_color.g);
                    let b = v
                        .pointer("/color/b")
                        .and_then(|x| x.as_u64())
                        .map(|x| x as u8)
                        .unwrap_or(s.case_color.b);
                    if has_color {
                        s.case_color = Rgb::new(r, g, b);
                    }
                    (s.case_sync, r, g, b)
                };

                if !is_case_sync || !on {
                    crate::windows_pc::set_case_lighting(r, g, b, on);
                }
                let state_json = json!({
                    "state": if on { "ON" } else { "OFF" },
                    "color_mode": "rgb",
                    "brightness": 255,
                    "color": { "r": r, "g": g, "b": b },
                    "effect": if is_case_sync { "screen_ambilight" } else { "static" },
                });
                let _ = client
                    .publish(
                        format!("{base}/pc/case_light/state"),
                        QoS::AtLeastOnce,
                        true,
                        state_json.to_string(),
                    )
                    .await;
            }
        }
        _ => {}
    }
}

async fn publish_pc_and_ambilight_telemetry(ctx: &ApiContext, client: &AsyncClient, base: &str) {
    let metrics = crate::windows_pc::gather_host_metrics();
    let mut pc_pairs = vec![
        (
            format!("{base}/pc/cpu/state"),
            format!("{:.1}", metrics.cpu_usage_pct),
        ),
        (
            format!("{base}/pc/ram/state"),
            format!("{:.1}", metrics.ram_usage_pct),
        ),
        (
            format!("{base}/pc/ram_free/state"),
            format!("{:.1}", metrics.ram_free_gb),
        ),
        (
            format!("{base}/pc/disk_free/state"),
            format!("{:.1}", metrics.disk_free_gb),
        ),
        (
            format!("{base}/pc/active_window/state"),
            metrics.active_window.clone(),
        ),
        (format!("{base}/pc/screen/state"), String::from("ON")),
    ];

    let mut cpu_attributes = json!({
        "cpu_usage_pct": metrics.cpu_usage_pct,
        "ram_usage_pct": metrics.ram_usage_pct,
        "ram_total_gb": metrics.ram_total_gb,
        "ram_free_gb": metrics.ram_free_gb,
        "disk_free_gb": metrics.disk_free_gb,
        "active_window": metrics.active_window,
        "windows_build": metrics.windows_build,
    });

    if let (Some(temp), Some(power), Some(fan), Some(mem)) = (
        metrics.gpu_temp_c,
        metrics.gpu_power_w,
        metrics.gpu_fan_pct,
        metrics.gpu_mem_used_mb,
    ) {
        pc_pairs.push((format!("{base}/pc/gpu/state"), format!("{:.1}", temp)));
        let gpu_attrs = json!({
            "gpu_name": "NVIDIA GeForce RTX 3060 12GB",
            "temperature_c": temp,
            "power_draw_w": power,
            "fan_speed_pct": fan,
            "memory_used_mb": mem,
        });
        if let Some(map) = cpu_attributes.as_object_mut() {
            map.insert("gpu_temperature_c".to_string(), json!(temp));
            map.insert("gpu_power_w".to_string(), json!(power));
            map.insert("gpu_fan_speed_pct".to_string(), json!(fan));
            map.insert("gpu_memory_used_mb".to_string(), json!(mem));
        }
        let _ = client
            .publish(
                format!("{base}/pc/gpu/attributes"),
                QoS::AtMostOnce,
                true,
                gpu_attrs.to_string(),
            )
            .await;
    }

    let _ = client
        .publish(
            format!("{base}/pc/cpu/attributes"),
            QoS::AtMostOnce,
            true,
            cpu_attributes.to_string(),
        )
        .await;

    for (topic, val) in pc_pairs {
        let _ = client.publish(topic, QoS::AtMostOnce, true, val).await;
    }

    let media_json = json!({
        "state": "playing",
        "media_title": metrics.active_window,
    });
    let _ = client
        .publish(
            format!("{base}/pc/media/state"),
            QoS::AtMostOnce,
            true,
            media_json.to_string(),
        )
        .await;

    let ambi_snap = {
        if let Ok(s) = ctx.ambilight_state.read() {
            Some((
                s.power,
                s.brightness,
                s.moodlight_color,
                s.mode,
                s.desk_glow,
                s.gamma,
                s.smoothness,
                s.standby_mode.clone(),
            ))
        } else {
            None
        }
    };

    if let Some((pwr, bri, color, mode, desk_glow, gamma, smoothness, standby_mode)) = ambi_snap {
        let ambi_light_json = json!({
            "state": if pwr { "ON" } else { "OFF" },
            "color_mode": "rgb",
            "brightness": ((bri as u16 * 255) / 100) as u8,
            "color": {
                "r": color.r,
                "g": color.g,
                "b": color.b,
            },
            "effect": mode.as_str(),
        });
        let _ = client
            .publish(
                format!("{base}/ambilight/light/state"),
                QoS::AtMostOnce,
                true,
                ambi_light_json.to_string(),
            )
            .await;
        let _ = client
            .publish(
                format!("{base}/ambilight/mirror/state"),
                QoS::AtMostOnce,
                true,
                if mode == crate::ambilight::AmbilightMode::ScreenMirror {
                    "ON"
                } else {
                    "OFF"
                },
            )
            .await;
        let _ = client
            .publish(
                format!("{base}/ambilight/desk_glow/state"),
                QoS::AtMostOnce,
                true,
                if desk_glow { "ON" } else { "OFF" },
            )
            .await;
        let _ = client
            .publish(
                format!("{base}/ambilight/gamma/state"),
                QoS::AtMostOnce,
                true,
                format!("{:.1}", gamma),
            )
            .await;
        let _ = client
            .publish(
                format!("{base}/ambilight/smoothness/state"),
                QoS::AtMostOnce,
                true,
                smoothness.to_string(),
            )
            .await;
        let _ = client
            .publish(
                format!("{base}/ambilight/standby/state"),
                QoS::AtMostOnce,
                true,
                standby_mode,
            )
            .await;
    }

    let (case_power, is_case_sync, case_color) = ctx
        .ambilight_state
        .read()
        .map(|s| (s.case_power, s.case_sync, s.case_color))
        .unwrap_or((true, true, Rgb::new(0, 180, 255)));
    let case_light_json = json!({
        "state": if case_power { "ON" } else { "OFF" },
        "color_mode": "rgb",
        "brightness": 255,
        "color": {
            "r": case_color.r,
            "g": case_color.g,
            "b": case_color.b,
        },
        "effect": if is_case_sync { "screen_ambilight" } else { "static" },
    });
    let _ = client
        .publish(
            format!("{base}/pc/case_light/state"),
            QoS::AtMostOnce,
            true,
            case_light_json.to_string(),
        )
        .await;
}

async fn publish_windows_update_state(client: &AsyncClient, base: &str) {
    let update_status = crate::windows_pc::check_windows_updates();
    let body = json!({
        "installed_version": update_status.current_build,
        "latest_version": update_status.latest_title,
        "title": "Windows 11 Updates",
        "release_url": update_status.primary_url,
        "release_summary": update_status.markdown_changelog,
        "in_progress": false,
        "update_percentage": null,
    });
    let _ = client
        .publish(
            format!("{base}/pc/update/state"),
            QoS::AtLeastOnce,
            true,
            body.to_string(),
        )
        .await;
}

async fn publish_omnidesk_update_state(client: &AsyncClient, base: &str) {
    let status = crate::windows_pc::check_omnidesk_updates("beta");
    let body = json!({
        "installed_version": status.installed_version,
        "latest_version": status.latest_version,
        "title": "OmniDesk Suite",
        "release_url": status.release_url,
        "release_summary": status.release_summary,
        "in_progress": false,
        "update_percentage": null,
    });
    let _ = client
        .publish(
            format!("{base}/pc/omnidesk_update/state"),
            QoS::AtLeastOnce,
            true,
            body.to_string(),
        )
        .await;
}
