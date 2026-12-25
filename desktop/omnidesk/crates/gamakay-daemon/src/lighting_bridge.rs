//! Real-Time 60 Hz RAM RGB Compositor, Windows 11 `LampArray` Named Pipe Server,
//! `UISettings` Accent Engine, `DXGI` Desktop Duplication Ambilight, and `WASAPI` Loopback Audio Visualizer.

use std::collections::BTreeMap;
use std::f32::consts::TAU;
use std::sync::{Arc, RwLock};
use std::thread;
use std::time::{Duration, Instant};

use gamakay_protocol::layout_tk75_iso::{
    CHASSIS_HEIGHT_UM, CHASSIS_WIDTH_UM, KeyKind, RGB_STREAM_SLOTS, TK75_ISO_KEYS,
    physical_led_keys,
};
use gamakay_protocol::{
    CoolerMasterRapidI, DeviceIdentity, DeviceRegistry, GamakayDevice, HaKeyEvent,
    HaOverlayEffect, HaZoneOverlay, HidChannel, HidTransport, LightSetting, MainLightEffect,
    PollingRate, Rgb, RtcTimestamp, ScreenCard, ScreenOrientation, ScreenSystemInfo,
    SideLightEffect, SideLightSetting,
};
use serde::Serialize;
use tokio::sync::{broadcast, mpsc};
use tracing::{debug, info, warn};
use windows::UI::ViewManagement::{UIColorType, UISettings};
use windows::Win32::Foundation::{CloseHandle, INVALID_HANDLE_VALUE};
use windows::Win32::Media::Audio::{
    AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK, IAudioCaptureClient, IAudioClient,
    IMMDeviceEnumerator, MMDeviceEnumerator, eConsole, eRender,
};
use windows::Win32::Storage::FileSystem::{PIPE_ACCESS_INBOUND, ReadFile};
use windows::Win32::System::Com::{
    CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx, CoTaskMemFree,
};
use windows::Win32::System::Pipes::{
    ConnectNamedPipe, CreateNamedPipeW, DisconnectNamedPipe, PIPE_READMODE_MESSAGE,
    PIPE_TYPE_MESSAGE, PIPE_UNLIMITED_INSTANCES, PIPE_WAIT,
};
use windows::core::HSTRING;

use crate::config::{DaemonConfig, LightingOwnerMode};

/// Total lamps exposed by `drivers/win11-lamparray-umdf` (`0..=81` = 82 ISO-DE keys, `82` = Side Lightbar).
pub const LAMP_COUNT: usize = 83;

/// IPC message opcodes received over `\\.\pipe\GamakeyLampArray` from the UMDF2 minidriver.
pub const IPC_MSG_AUTONOMOUS: u8 = 0x01;
pub const IPC_MSG_MULTI_UPDATE: u8 = 0x02;
pub const IPC_MSG_RANGE_UPDATE: u8 = 0x03;

/// Commands dispatched from MQTT / REST / WebSocket handlers to the hardware worker thread.
#[derive(Debug, Clone)]
pub enum HardwareCommand {
    SetProfile(u8),
    SetPollingRate(PollingRate),
    SetMainLight(LightSetting),
    SetSideLight(SideLightSetting),
    UploadScreenCard {
        card: ScreenCard,
        slot: u8,
        orientation: ScreenOrientation,
    },
    ResetScreenToClock,
    ClearRamFrame,
    SyncClock(RtcTimestamp),
    SetScreenPower(bool),
    SetSingleKeyMagnetism(gamakay_protocol::KeyMagnetismConfig),
    SetAllKeyMagnetism(gamakay_protocol::KeyMagnetismConfig),
    BindKeyAction {
        profile: u8,
        fn_layer: bool,
        matrix_slot: u8,
        assignment: gamakay_protocol::KeyAssignment,
    },
}

/// Real-time events broadcast from the daemon to MQTT & WebSocket subscribers.
#[derive(Debug, Clone, Serialize)]
#[serde(tag = "event", rename_all = "snake_case")]
pub enum DaemonEvent {
    SmartHomeKey(HaKeyEvent),
    Telemetry {
        battery_pct: u8,
        online: bool,
        profile: u8,
        polling_hz: u16,
        lighting_owner: String,
    },
}

#[derive(Debug, Clone)]
struct ActiveOverlay {
    spec: HaZoneOverlay,
    created_at: Instant,
    expires_at: Option<Instant>,
}

/// Summary of any connected OmniDesk keyboard (GamaKay, Akko 5075, CM Storm Rapid-i).
#[derive(Debug, Clone, Serialize)]
pub struct ConnectedKeyboardInfo {
    pub id: String,
    pub model_name: String,
    pub vid: u16,
    pub pid: u16,
    pub dev_id: u32,
    pub firmware_version: String,
    pub connection_mode: String,
    pub online: bool,
    pub battery_pct: Option<u8>,
    pub has_rgb: bool,
    pub has_screen: bool,
    pub has_hall_effect: bool,
    pub has_side_led: bool,
    pub has_rotary_knob: bool,
    pub layout: &'static str,
}

/// Shared state across the Named Pipe listener, HTTP/MQTT servers, and 60 Hz USB compositor.
pub struct SharedLightingState {
    pub requested_mode: LightingOwnerMode,
    pub fallback_mode: LightingOwnerMode,
    /// `false` when Windows 11 Dynamic Lighting actively owns the LampArray (`LampArrayControl(0)`).
    pub win11_autonomous: bool,
    /// 82 key lamps (`0..82`) + 1 side-bar lamp (`82`).
    pub win11_lamps: [Rgb; LAMP_COUNT],
    /// Ordered physical key index `0..82` -> `matrix_slot`.
    pub lamp_to_slot: [u8; 82],
    active_overlays: BTreeMap<u8, ActiveOverlay>,
    pub last_identity: Option<DeviceIdentity>,
    pub active_profile: u8,
    pub polling_hz: u16,
    pub main_light: LightSetting,
    pub side_light: SideLightSetting,
    pub last_screen_message: String,
    pub tft_date_format: String,
    pub auto_live_tft_theme: Option<String>,
    pub auto_live_tft_orientation: ScreenOrientation,
    pub magnetism_configs: Vec<gamakay_protocol::KeyMagnetismConfig>,
    pub connected_keyboards: Vec<ConnectedKeyboardInfo>,
}

impl SharedLightingState {
    pub fn new(cfg: &DaemonConfig) -> Self {
        let mut lamp_to_slot = [0u8; 82];
        for (idx, k) in physical_led_keys().enumerate() {
            if idx < 82 {
                lamp_to_slot[idx] = k.matrix_slot;
            }
        }
        Self {
            requested_mode: cfg.lighting_mode,
            fallback_mode: cfg.fallback_mode,
            win11_autonomous: true,
            win11_lamps: [Rgb::BLACK; LAMP_COUNT],
            lamp_to_slot,
            active_overlays: BTreeMap::new(),
            last_identity: None,
            active_profile: 0,
            polling_hz: 8000,
            main_light: LightSetting::default(),
            side_light: SideLightSetting::default(),
            last_screen_message: String::new(),
            tft_date_format: String::from("DD.MM.YY"),
            auto_live_tft_theme: Some("pc".to_string()),
            auto_live_tft_orientation: ScreenOrientation::Normal,
            magnetism_configs: Vec::new(),
            connected_keyboards: Vec::new(),
        }
    }

    /// Resolve which lighting engine effectively owns the base RGB frame right now.
    pub fn effective_owner(&self) -> LightingOwnerMode {
        if self.requested_mode == LightingOwnerMode::Win11LampArray {
            if !self.win11_autonomous {
                LightingOwnerMode::Win11LampArray
            } else {
                self.fallback_mode
            }
        } else {
            self.requested_mode
        }
    }

    pub fn upsert_overlay(&mut self, overlay: HaZoneOverlay) {
        if overlay.effect == HaOverlayEffect::Clear {
            self.active_overlays.remove(&overlay.overlay_id);
            return;
        }
        let now = Instant::now();
        let expires_at =
            (overlay.ttl_sec > 0).then(|| now + Duration::from_secs(u64::from(overlay.ttl_sec)));
        self.active_overlays.insert(
            overlay.overlay_id,
            ActiveOverlay {
                spec: overlay,
                created_at: now,
                expires_at,
            },
        );
    }

    pub fn has_active_overlays(&mut self) -> bool {
        let now = Instant::now();
        self.active_overlays
            .retain(|_, ov| ov.expires_at.is_none_or(|exp| now < exp));
        !self.active_overlays.is_empty()
    }

    /// Composite active Home Assistant zone alert overlays onto `frame` at timestamp `now`.
    pub fn composite_overlays(&mut self, frame: &mut [Rgb; RGB_STREAM_SLOTS], now: Instant) {
        self.active_overlays
            .retain(|_, ov| ov.expires_at.is_none_or(|exp| now < exp));

        for ov in self.active_overlays.values() {
            let elapsed = now.duration_since(ov.created_at).as_secs_f32();
            let alpha: f32 = match ov.spec.effect {
                HaOverlayEffect::Solid => 1.0,
                HaOverlayEffect::Blink => {
                    if ((elapsed * 3.0) as u32).is_multiple_of(2) {
                        1.0
                    } else {
                        0.08
                    }
                }
                HaOverlayEffect::Pulse => (elapsed * TAU * 1.2).sin() * 0.45 + 0.55,
                HaOverlayEffect::Clear => 0.0,
            };

            for (slot, px) in frame.iter_mut().enumerate().take(RGB_STREAM_SLOTS) {
                if (ov.spec.slot_mask & (1u128 << slot)) != 0 {
                    let bg = *px;
                    let fg = ov.spec.color;
                    *px = Rgb::new(
                        ((fg.r as f32) * alpha + (bg.r as f32) * (1.0 - alpha)).round() as u8,
                        ((fg.g as f32) * alpha + (bg.g as f32) * (1.0 - alpha)).round() as u8,
                        ((fg.b as f32) * alpha + (bg.b as f32) * (1.0 - alpha)).round() as u8,
                    );
                }
            }
        }
    }
}

/// Read the current Windows 11 system accent color via WinRT `UISettings`.
pub fn read_windows_accent_color() -> Rgb {
    if let Ok(ui) = UISettings::new()
        && let Ok(c) = ui.GetColorValue(UIColorType::Accent)
    {
        return Rgb::new(c.R, c.G, c.B);
    }
    Rgb::new(0, 170, 255)
}

/// Parse a binary IPC message emitted by `drivers/win11-lamparray-umdf` and update `SharedLightingState`.
pub fn apply_lamp_array_ipc_packet(state: &mut SharedLightingState, msg: &[u8]) {
    if msg.is_empty() {
        return;
    }
    match msg[0] {
        IPC_MSG_AUTONOMOUS if msg.len() >= 2 => {
            let autonomous = msg[1] != 0;
            if state.win11_autonomous != autonomous {
                info!(
                    autonomous,
                    "Windows 11 Dynamic Lighting autonomous mode changed"
                );
                state.win11_autonomous = autonomous;
            }
        }
        IPC_MSG_MULTI_UPDATE if msg.len() >= 2 => {
            let count = usize::from(msg[1]);
            let mut off = 2usize;
            for _ in 0..count {
                if off + 6 > msg.len() {
                    break;
                }
                let lamp_id = usize::from(u16::from_le_bytes([msg[off], msg[off + 1]]));
                let r = msg[off + 2];
                let g = msg[off + 3];
                let b = msg[off + 4];
                let intensity = msg[off + 5];
                if lamp_id < LAMP_COUNT {
                    state.win11_lamps[lamp_id] = Rgb::new(r, g, b).scale(intensity);
                }
                off += 6;
            }
        }
        IPC_MSG_RANGE_UPDATE if msg.len() >= 9 => {
            let start_id = usize::from(u16::from_le_bytes([msg[1], msg[2]]));
            let end_id = usize::from(u16::from_le_bytes([msg[3], msg[4]])).min(LAMP_COUNT - 1);
            let color = Rgb::new(msg[5], msg[6], msg[7]).scale(msg[8]);
            if start_id <= end_id {
                for slot in &mut state.win11_lamps[start_id..=end_id] {
                    *slot = color;
                }
            }
        }
        _ => {
            debug!(
                opcode = msg[0],
                len = msg.len(),
                "Unknown LampArray IPC packet"
            );
        }
    }
}

/// Spawn the Windows Named Pipe server (`\\.\pipe\GamakeyLampArray`) on a dedicated background OS thread.
pub fn spawn_lamp_array_pipe_server(pipe_name: String, state: Arc<RwLock<SharedLightingState>>) {
    thread::Builder::new()
        .name("lamparray-pipe".into())
        .spawn(move || {
            let wide_name = HSTRING::from(&pipe_name);
            info!(pipe = %pipe_name, "Listening for Windows 11 Dynamic Lighting UMDF2 bridge");

            loop {
                let handle = unsafe {
                    CreateNamedPipeW(
                        &wide_name,
                        PIPE_ACCESS_INBOUND,
                        PIPE_TYPE_MESSAGE | PIPE_READMODE_MESSAGE | PIPE_WAIT,
                        PIPE_UNLIMITED_INSTANCES,
                        0,
                        4096,
                        0,
                        None,
                    )
                };

                if handle == INVALID_HANDLE_VALUE {
                    let err = unsafe { windows::Win32::Foundation::GetLastError() };
                    warn!(error_code = ?err, "CreateNamedPipeW returned INVALID_HANDLE_VALUE; retrying in 2s");
                    thread::sleep(Duration::from_secs(2));
                    continue;
                }

                let connected = unsafe { ConnectNamedPipe(handle, None) }.is_ok();
                if connected {
                    info!("UMDF2 Virtual LampArray driver connected to Named Pipe");
                    let mut buf = [0u8; 2048];
                    loop {
                        let mut bytes_read = 0u32;
                        let ok = unsafe {
                            ReadFile(handle, Some(&mut buf), Some(&mut bytes_read), None)
                        }
                        .is_ok();
                        if !ok || bytes_read == 0 {
                            break;
                        }
                        if let Ok(mut guard) = state.write() {
                            apply_lamp_array_ipc_packet(&mut guard, &buf[..bytes_read as usize]);
                        }
                    }
                    info!("UMDF2 Virtual LampArray driver disconnected");
                }

                unsafe {
                    let _ = DisconnectNamedPipe(handle);
                    let _ = CloseHandle(handle);
                }
            }
        })
        .expect("Failed to spawn LampArray Named Pipe thread");
}

// -----------------------------------------------------------------------------
// WASAPI System Audio Loopback Visualizer
// -----------------------------------------------------------------------------

pub(crate) struct WasapiAudioVisualizer {
    capture: IAudioCaptureClient,
    channels: usize,
    is_float: bool,
    band_levels: [f32; 16],
}

impl WasapiAudioVisualizer {
    pub(crate) fn try_new() -> Option<Self> {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
            let enumerator: IMMDeviceEnumerator =
                CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL).ok()?;
            let endpoint = enumerator.GetDefaultAudioEndpoint(eRender, eConsole).ok()?;
            let client: IAudioClient = endpoint.Activate(CLSCTX_ALL, None).ok()?;
            let mix_ptr = client.GetMixFormat().ok()?;
            let channels = usize::from((*mix_ptr).nChannels).max(1);
            let bits = (*mix_ptr).wBitsPerSample;
            let is_float = bits == 32;

            let init_ok = client
                .Initialize(
                    AUDCLNT_SHAREMODE_SHARED,
                    AUDCLNT_STREAMFLAGS_LOOPBACK,
                    200_000, // 20 ms
                    0,
                    mix_ptr,
                    None,
                )
                .is_ok();
            CoTaskMemFree(Some(mix_ptr as *const _));
            if !init_ok {
                return None;
            }
            let capture: IAudioCaptureClient = client.GetService().ok()?;
            client.Start().ok()?;

            Some(Self {
                capture,
                channels,
                is_float,
                band_levels: [0.0; 16],
            })
        }
    }

    fn render_frame(&mut self, t_sec: f32) -> [Rgb; RGB_STREAM_SLOTS] {
        // Decay existing bands smoothly
        for b in &mut self.band_levels {
            *b *= 0.84;
        }

        unsafe {
            while let Ok(pkt_frames) = self.capture.GetNextPacketSize() {
                if pkt_frames == 0 {
                    break;
                }
                let mut data_ptr = std::ptr::null_mut();
                let mut num_frames = 0u32;
                let mut flags = 0u32;
                if self
                    .capture
                    .GetBuffer(&mut data_ptr, &mut num_frames, &mut flags, None, None)
                    .is_err()
                {
                    break;
                }
                if self.is_float && !data_ptr.is_null() && num_frames > 0 {
                    let samples = std::slice::from_raw_parts(
                        data_ptr as *const f32,
                        (num_frames as usize) * self.channels,
                    );
                    let chunk_size = (samples.len() / 16).max(1);
                    for (band, chunk) in samples.chunks(chunk_size).take(16).enumerate() {
                        let rms =
                            (chunk.iter().map(|s| s * s).sum::<f32>() / chunk.len() as f32).sqrt();
                        let boosted = (rms * 5.5).min(1.0);
                        if boosted > self.band_levels[band] {
                            self.band_levels[band] = boosted;
                        }
                    }
                }
                let _ = self.capture.ReleaseBuffer(num_frames);
            }
        }

        let mut out = [Rgb::BLACK; RGB_STREAM_SLOTS];
        for k in &TK75_ISO_KEYS {
            if k.kind != KeyKind::Key {
                continue;
            }
            let slot = usize::from(k.matrix_slot);
            if slot >= RGB_STREAM_SLOTS {
                continue;
            }
            let col = (((k.x_um as usize) * 16) / (CHASSIS_WIDTH_UM as usize)).min(15);
            let row_from_bottom = 1.0 - (k.y_um as f32 / CHASSIS_HEIGHT_UM as f32);
            let level = self.band_levels[col];
            if level >= row_from_bottom * 0.92 {
                let hue = (col as f32 / 16.0) * TAU + t_sec * 0.7;
                let c = Rgb::new(
                    ((hue.sin() * 0.5 + 0.5) * 255.0) as u8,
                    (((hue + 2.1).sin() * 0.5 + 0.5) * 255.0) as u8,
                    (((hue + 4.2).sin() * 0.5 + 0.5) * 255.0) as u8,
                );
                out[slot] = c;
            } else {
                out[slot] = Rgb::new(4, 8, 18);
            }
        }
        out
    }

    pub(crate) fn sample_bands(&mut self, t_sec: f32) -> [f32; 16] {
        let _ = self.render_frame(t_sec);
        self.band_levels
    }
}

// -----------------------------------------------------------------------------
// Dedicated 60 Hz USB HID Hardware Worker Thread
// -----------------------------------------------------------------------------

pub fn spawn_usb_hardware_worker(
    cfg: DaemonConfig,
    state: Arc<RwLock<SharedLightingState>>,
    ambilight_state: Arc<RwLock<crate::ambilight::AmbilightRuntimeState>>,
    mut cmd_rx: mpsc::UnboundedReceiver<HardwareCommand>,
    event_tx: broadcast::Sender<DaemonEvent>,
) {
    thread::Builder::new()
        .name("gamakay-usb-worker".into())
        .spawn(move || {
            let frame_interval =
                Duration::from_secs_f64(1.0 / f64::from(cfg.target_fps.clamp(15, 120)));
            let start_instant = Instant::now();
            let mut audio_vis: Option<WasapiAudioVisualizer> = None;
            let mut last_clock_sync = Instant::now() - Duration::from_secs(3600);
            let mut last_screen_sysinfo = Instant::now() - Duration::from_secs(3600);
            let mut last_telemetry = Instant::now() - Duration::from_secs(3600);
            let mut last_side_color: Option<Rgb> = None;
            let mut last_side_sync_at = Instant::now() - Duration::from_secs(10);
            let mut last_ram_sync_active = false;
            let mut accent_cache = read_windows_accent_color();
            let mut last_accent_poll = Instant::now();
            let mut was_idle = false;
            let mut last_idle_blank = Instant::now() - Duration::from_secs(10);

            // Background non-blocking host metrics sampler so 60 Hz USB RGB streaming never stalls on nvidia-smi/WMI
            let cached_metrics = Arc::new(RwLock::new(crate::windows_pc::gather_host_metrics()));
            {
                let metrics_ref = Arc::clone(&cached_metrics);
                let _ = thread::Builder::new()
                    .name("omnidesk-metrics-sampler".into())
                    .spawn(move || {
                        loop {
                            thread::sleep(Duration::from_secs(5));
                            let m = crate::windows_pc::gather_host_metrics();
                            if let Ok(mut w) = metrics_ref.write() {
                                *w = m;
                            }
                        }
                    });
            }

            loop {
                let mut devs = match GamakayDevice::open_all() {
                    Ok(list) if !list.is_empty() => list,
                    Ok(_) => {
                        debug!("No RY5088/Akko keyboard connected; retrying in 2s");
                        thread::sleep(Duration::from_secs(2));
                        continue;
                    }
                    Err(e) => {
                        debug!(error = %e, "Keyboard not connected; retrying in 2s");
                        thread::sleep(Duration::from_secs(2));
                        continue;
                    }
                };
                let mut dev = devs.remove(0);
                let mut secondary_devs = devs;

                if let Ok(id) = dev.read_identity() {
                    info!(
                        model = %id.model_name,
                        dev_id = id.dev_id,
                        usb_ver = format!("0x{:04X}", id.usb_version),
                        battery = id.battery_pct,
                        "Connected to GamaKay keyboard"
                    );
                    let prof = dev.get_profile().unwrap_or(0);
                    let poll = dev
                        .get_polling_rate()
                        .map(PollingRate::as_hz)
                        .unwrap_or(8000);
                    let mled = dev.get_light_setting().unwrap_or_default();
                    let sled = dev.get_side_light_setting().unwrap_or_default();
                    let mcfgs = dev.get_all_magnetism_configs().unwrap_or_default();
                    if let Ok(mut guard) = state.write() {
                        guard.last_identity = Some(id);
                        guard.active_profile = prof;
                        guard.polling_hz = poll;
                        guard.main_light = mled;
                        guard.side_light = sled;
                        guard.magnetism_configs = mcfgs;
                    }
                    let _ = dev.sync_screen_clock(now_rtc_timestamp());
                }

                // Main 60 Hz event & streaming loop while device stays connected
                loop {
                    let tick_start = Instant::now();

                    // 1. Drain pending control commands from MQTT / REST / WS
                    while let Ok(cmd) = cmd_rx.try_recv() {
                        match cmd {
                            HardwareCommand::SetProfile(p) => {
                                if dev.set_profile(p).is_ok()
                                    && let Ok(mut g) = state.write()
                                {
                                    g.active_profile = p;
                                }
                            }
                            HardwareCommand::SetPollingRate(r) => {
                                if dev.set_polling_rate(r).is_ok()
                                    && let Ok(mut g) = state.write()
                                {
                                    g.polling_hz = r.as_hz();
                                }
                            }
                            HardwareCommand::SetMainLight(l) => {
                                if dev.set_light_setting(&l).is_ok()
                                    && let Ok(mut g) = state.write()
                                {
                                    g.main_light = l;
                                }
                            }
                            HardwareCommand::SetSideLight(s) => {
                                if dev.set_side_light_setting(&s).is_ok()
                                    && let Ok(mut g) = state.write()
                                {
                                    g.side_light = s;
                                }
                            }
                            HardwareCommand::ClearRamFrame => {
                                let _ = dev.stream_ram_rgb(&[Rgb::BLACK; RGB_STREAM_SLOTS]);
                            }
                            HardwareCommand::SyncClock(ts) => {
                                let _ = dev.sync_screen_clock(ts);
                            }
                            HardwareCommand::SetScreenPower(on) => {
                                if !on {
                                    // Screen off: blank black screen frame
                                    let blank_card = ScreenCard {
                                        title: String::new(),
                                        value: String::new(),
                                        subtitle: String::new(),
                                        footer: String::new(),
                                        accent_color: Rgb::BLACK,
                                        bg_color: Rgb::BLACK,
                                    };
                                    let _ = dev.upload_tft_rgb565_frame(
                                        0,
                                        0,
                                        1,
                                        10,
                                        &blank_card.render_rgb565(),
                                    );
                                } else {
                                    let _ = dev.sync_screen_clock(now_rtc_timestamp());
                                }
                            }
                            HardwareCommand::ResetScreenToClock => {
                                let _ = dev.sync_screen_clock(now_rtc_timestamp());
                                let m = crate::windows_pc::gather_host_metrics();
                                let mem_used =
                                    (m.ram_total_gb - m.ram_free_gb).max(0.0).round() as u16;
                                let mem_tot = m.ram_total_gb.round() as u16;
                                let disk_avail = m.disk_free_gb.round() as u16;
                                let disk_tot = m.disk_total_gb.round() as u16;
                                let cpu_pct = m.cpu_usage_pct.clamp(0.0, 100.0).round() as u8;
                                let temp_c =
                                    m.gpu_temp_c.unwrap_or(45.0).clamp(0.0, 120.0).round() as u8;

                                let info = ScreenSystemInfo {
                                    disk_available_gb: disk_avail,
                                    disk_total_gb: disk_tot,
                                    mem_used_gb: mem_used,
                                    mem_total_gb: mem_tot,
                                    cpu_usage_pct: cpu_pct,
                                    cpu_temp_c: temp_c,
                                    net_up_gb: 0,
                                    net_down_gb: 0,
                                };
                                let _ = dev.push_screen_system_info(info);
                            }
                            HardwareCommand::UploadScreenCard {
                                card,
                                slot,
                                orientation,
                            } => {
                                let rgb565 = card.render_rgb565_oriented(orientation);
                                if let Err(e) = dev.upload_tft_rgb565_frame(slot, 0, 1, 10, &rgb565)
                                {
                                    warn!(error = %e, "Failed to upload TFT card");
                                }
                            }
                            HardwareCommand::SetSingleKeyMagnetism(item) => {
                                let _ = dev.set_single_key_magnetism(&item);
                                if let Ok(mut g) = state.write() {
                                    if let Some(pos) = g
                                        .magnetism_configs
                                        .iter()
                                        .position(|c| c.matrix_slot == item.matrix_slot)
                                    {
                                        g.magnetism_configs[pos] = item;
                                    } else {
                                        g.magnetism_configs.push(item);
                                    }
                                }
                            }
                            HardwareCommand::SetAllKeyMagnetism(template) => {
                                if let Ok(mut all) = dev.get_all_magnetism_configs() {
                                    for item in &mut all {
                                        item.mode = template.mode;
                                        item.rapid_trigger = template.rapid_trigger;
                                        item.actuation_mm = template.actuation_mm;
                                        item.release_mm = template.release_mm;
                                        item.rt_press_mm = template.rt_press_mm;
                                        item.rt_lift_mm = template.rt_lift_mm;
                                        item.top_deadzone_mm = template.top_deadzone_mm;
                                        item.bottom_deadzone_mm = template.bottom_deadzone_mm;
                                        let _ = dev.set_single_key_magnetism(item);
                                    }
                                    if let Ok(mut g) = state.write() {
                                        g.magnetism_configs = all;
                                    }
                                }
                            }
                            HardwareCommand::BindKeyAction {
                                profile,
                                fn_layer,
                                matrix_slot,
                                assignment,
                            } => {
                                if fn_layer {
                                    let _ = dev.set_single_fn_key(
                                        gamakay_protocol::OsMode::Windows,
                                        0,
                                        matrix_slot,
                                        assignment,
                                    );
                                } else {
                                    let zero_based = profile.saturating_sub(1).min(3);
                                    let _ = dev.set_single_key(zero_based, matrix_slot, assignment);
                                }
                            }
                        }
                    }

                    // 2. Poll MI_01 for Smart-Home KC_HA_* key events (0xB3)
                    if let Ok(Some(ev)) = dev.poll_ha_key_event() {
                        let _ = event_tx.send(DaemonEvent::SmartHomeKey(ev));
                    }

                    // 3. Periodic RAM RTC clock sync (0x28) and live hardware telemetry (0x22)
                    // Staggered so 0x28 and 0x22 never collide on the same USB HID tick.
                    let clock_interval = if cfg.clock_sync_interval_sec == 0 {
                        0
                    } else {
                        cfg.clock_sync_interval_sec.clamp(10, 30)
                    };
                    let mut synced_clock_this_tick = false;
                    if clock_interval > 0
                        && last_clock_sync.elapsed() >= Duration::from_secs(clock_interval)
                    {
                        let mut ts = now_rtc_timestamp();
                        if let Ok(g) = state.read() {
                            ts.date_format = match g.tft_date_format.as_str() {
                                "DD.MM.YYYY" => 1,
                                "YYYY-MM-DD" => 2,
                                "MM/DD/YYYY" => 3,
                                _ => 0,
                            };
                        }
                        if let Err(e) = dev.sync_screen_clock(ts) {
                            warn!(error = %e, "Failed to sync TFT RTC clock (0x28)");
                        }
                        last_clock_sync = Instant::now();
                        synced_clock_this_tick = true;
                    }

                    // Periodic Hardware Monitor Screen Update (Opcode 0x22, RAM-only, every 5s — non-blocking)
                    if !synced_clock_this_tick
                        && last_screen_sysinfo.elapsed() >= Duration::from_secs(5)
                    {
                        last_screen_sysinfo = Instant::now();
                        if let Ok(m) = cached_metrics.read() {
                            let mem_used = (m.ram_total_gb - m.ram_free_gb).max(0.0).round() as u16;
                            let mem_tot = m.ram_total_gb.round() as u16;
                            let disk_avail = m.disk_free_gb.round() as u16;
                            let disk_tot = m.disk_total_gb.round() as u16;
                            let cpu_pct = m.cpu_usage_pct.clamp(0.0, 100.0).round() as u8;
                            let temp_c =
                                m.gpu_temp_c.unwrap_or(45.0).clamp(0.0, 120.0).round() as u8;

                            let info = ScreenSystemInfo {
                                disk_available_gb: disk_avail,
                                disk_total_gb: disk_tot,
                                mem_used_gb: mem_used,
                                mem_total_gb: mem_tot,
                                cpu_usage_pct: cpu_pct,
                                cpu_temp_c: temp_c,
                                net_up_gb: 0,
                                net_down_gb: 0,
                            };
                            if let Err(e) = dev.push_screen_system_info(info) {
                                warn!(error = %e, "Failed to push TFT system info (0x22)");
                            }
                        }
                    }

                    // 4. Periodic battery/telemetry broadcast every 15s
                    if last_telemetry.elapsed() >= Duration::from_secs(15) {
                        if let Ok((bat, online)) = dev.channel_mut().read_battery_status()
                            && let Ok(mut g) = state.write()
                        {
                            if let Some(ref mut id) = g.last_identity {
                                id.battery_pct = bat;
                                id.is_online = online;
                            }
                            let _ = event_tx.send(DaemonEvent::Telemetry {
                                battery_pct: bat,
                                online,
                                profile: g.active_profile + 1,
                                polling_hz: g.polling_hz,
                                lighting_owner: g.effective_owner().as_str().to_owned(),
                            });
                        }
                        last_telemetry = Instant::now();
                    }

                    // 5. Auto-off Keyboard LEDs on user idle (15+ min), wake immediately on input
                    let idle_active = crate::windows_pc::is_user_idle(cfg.idle_off_minutes);
                    let (owner, has_overlays) = if let Ok(mut g) = state.write() {
                        (g.effective_owner(), g.has_active_overlays())
                    } else {
                        (LightingOwnerMode::Hardware, false)
                    };

                    if idle_active {
                        if !was_idle {
                            info!(
                                idle_off_minutes = cfg.idle_off_minutes,
                                "User idle — turning off Keyboard LEDs until next input"
                            );
                            let _ = dev.set_side_light_setting(&SideLightSetting {
                                effect: SideLightEffect::Off,
                                speed: 2,
                                brightness: 0,
                                option: 0,
                                dazzle: false,
                                color: Rgb::BLACK,
                            });
                            last_side_color = Some(Rgb::BLACK);
                            was_idle = true;
                        }
                        if last_idle_blank.elapsed() >= Duration::from_millis(500) {
                            if let Err(e) = dev.stream_ram_rgb(&[Rgb::BLACK; RGB_STREAM_SLOTS]) {
                                warn!(error = %e, "HID stream interrupted during idle; reconnecting...");
                                break;
                            }
                            last_idle_blank = Instant::now();
                        }
                        let elapsed = tick_start.elapsed();
                        if elapsed < frame_interval {
                            thread::sleep(frame_interval - elapsed);
                        }
                        continue;
                    } else if was_idle {
                        info!("User activity detected — waking Keyboard LEDs");
                        was_idle = false;
                        last_side_color = None;
                        if let Ok(g) = state.read() {
                            let _ = dev.set_side_light_setting(&g.side_light);
                            if owner == LightingOwnerMode::Hardware {
                                let _ = dev.set_light_setting(&g.main_light);
                            }
                        }
                    }

                    // 6. Compute and stream 60 Hz RAM RGB frame (Opcode 0x0F) if active

                    if owner != LightingOwnerMode::Hardware || has_overlays {
                        if !last_ram_sync_active {
                            if let Err(e) = dev.enter_ram_rgb_sync_mode(4) {
                                warn!(error = %e, "Failed to switch keyboard into ScreenColor (0x0F) sync mode");
                            } else if let Ok(mut g) = state.write() {
                                g.main_light.effect = MainLightEffect::ScreenColor;
                                g.main_light.brightness = 4;
                            }
                            last_ram_sync_active = true;
                        }
                        let t_sec = start_instant.elapsed().as_secs_f32();
                        let mut frame = match owner {
                            LightingOwnerMode::Win11LampArray => {
                                let mut f = [Rgb::BLACK; RGB_STREAM_SLOTS];
                                if let Ok(g) = state.read() {
                                    for i in 0..82 {
                                        let slot = usize::from(g.lamp_to_slot[i]);
                                        if slot < RGB_STREAM_SLOTS {
                                            f[slot] = g.win11_lamps[i];
                                        }
                                    }
                                    // Sync Lamp 82 to Side Lightbar only when color changes
                                    let side_c = g.win11_lamps[82];
                                    if last_side_color != Some(side_c) {
                                        let _ = dev.set_side_light_setting(&SideLightSetting {
                                            effect: if side_c == Rgb::BLACK {
                                                SideLightEffect::Off
                                            } else {
                                                SideLightEffect::AlwaysOn
                                            },
                                            speed: 2,
                                            brightness: 4,
                                            option: 0,
                                            dazzle: false,
                                            color: side_c,
                                        });
                                        last_side_color = Some(side_c);
                                    }
                                }
                                f
                            }
                            LightingOwnerMode::WinAccent => {
                                if last_accent_poll.elapsed() >= Duration::from_secs(3) {
                                    accent_cache = read_windows_accent_color();
                                    last_accent_poll = Instant::now();
                                }
                                let mut f = [Rgb::BLACK; RGB_STREAM_SLOTS];
                                for k in physical_led_keys() {
                                    let slot = usize::from(k.matrix_slot);
                                    if slot < RGB_STREAM_SLOTS {
                                        let wave = ((k.x_um as f32 / CHASSIS_WIDTH_UM as f32)
                                            * TAU
                                            - t_sec * 1.8)
                                            .sin()
                                            * 0.25
                                            + 0.75;
                                        f[slot] = accent_cache.scale((wave * 255.0) as u8);
                                    }
                                }
                                f
                            }
                            LightingOwnerMode::ScreenAmbilight => {
                                let (desk_glow, ambi_active) = ambilight_state
                                    .read()
                                    .map(|s| (s.desk_glow_colors, s.power && s.desk_glow))
                                    .unwrap_or(([Rgb::new(0, 40, 80); 16], true));
                                if !ambi_active {
                                    if last_side_color != Some(Rgb::BLACK) {
                                        let _ = dev.set_side_light_setting(&SideLightSetting {
                                            effect: SideLightEffect::Off,
                                            speed: 2,
                                            brightness: 0,
                                            option: 0,
                                            dazzle: false,
                                            color: Rgb::BLACK,
                                        });
                                        last_side_color = Some(Rgb::BLACK);
                                    }
                                    [Rgb::BLACK; RGB_STREAM_SLOTS]
                                } else {
                                    let mut boosted = [Rgb::BLACK; 16];
                                    let mut sum_r = 0u32;
                                    let mut sum_g = 0u32;
                                    let mut sum_b = 0u32;
                                    for (i, &c) in desk_glow.iter().enumerate() {
                                        let bc = boost_keyboard_ambilight(c);
                                        boosted[i] = bc;
                                        sum_r += u32::from(bc.r);
                                        sum_g += u32::from(bc.g);
                                        sum_b += u32::from(bc.b);
                                    }
                                    let avg_side = Rgb::new(
                                        (sum_r / 16) as u8,
                                        (sum_g / 16) as u8,
                                        (sum_b / 16) as u8,
                                    );
                                    if last_side_sync_at.elapsed() >= Duration::from_millis(250) {
                                        let prev = last_side_color.unwrap_or(Rgb::BLACK);
                                        let delta = (i16::from(avg_side.r) - i16::from(prev.r))
                                            .abs()
                                            + (i16::from(avg_side.g) - i16::from(prev.g)).abs()
                                            + (i16::from(avg_side.b) - i16::from(prev.b)).abs();
                                        if last_side_color.is_none() || delta >= 18 {
                                            let _ =
                                                dev.set_side_light_setting(&SideLightSetting {
                                                    effect: if avg_side == Rgb::BLACK {
                                                        SideLightEffect::Off
                                                    } else {
                                                        SideLightEffect::AlwaysOn
                                                    },
                                                    speed: 2,
                                                    brightness: 4,
                                                    option: 0,
                                                    dazzle: false,
                                                    color: avg_side,
                                                });
                                            last_side_color = Some(avg_side);
                                            last_side_sync_at = Instant::now();
                                        }
                                    }
                                    let mut f = [Rgb::BLACK; RGB_STREAM_SLOTS];
                                    for key in physical_led_keys() {
                                        let slot = usize::from(key.matrix_slot);
                                        if slot < RGB_STREAM_SLOTS {
                                            let col = (((key.x_um as u64) * 16)
                                                / u64::from(CHASSIS_WIDTH_UM))
                                            .min(15)
                                                as usize;
                                            f[slot] = boosted[col];
                                        }
                                    }
                                    f
                                }
                            }
                            LightingOwnerMode::AudioRhythm => {
                                if audio_vis.is_none() {
                                    audio_vis = WasapiAudioVisualizer::try_new();
                                }
                                audio_vis
                                    .as_mut()
                                    .map(|a| a.render_frame(t_sec))
                                    .unwrap_or([Rgb::new(10, 0, 30); RGB_STREAM_SLOTS])
                            }
                            LightingOwnerMode::Hardware => [Rgb::BLACK; RGB_STREAM_SLOTS],
                        };

                        if let Ok(mut g) = state.write() {
                            g.composite_overlays(&mut frame, tick_start);
                        }

                        if let Err(e) = dev.stream_ram_rgb(&frame) {
                            warn!(error = %e, "HID stream interrupted; reconnecting...");
                            break;
                        }
                        for sec in &mut secondary_devs {
                            let _ = sec.stream_ram_rgb(&frame);
                        }
                    } else if last_ram_sync_active || last_side_color.is_some() {
                        // When transitioning from host streaming to hardware/off, clear SRAM with black frame once
                        let _ = dev.stream_ram_rgb(&[Rgb::BLACK; RGB_STREAM_SLOTS]);
                        for sec in &mut secondary_devs {
                            let _ = sec.stream_ram_rgb(&[Rgb::BLACK; RGB_STREAM_SLOTS]);
                        }
                        last_side_color = None;
                        last_ram_sync_active = false;
                        if let Ok(g) = state.read() {
                            if g.main_light.effect != MainLightEffect::ScreenColor {
                                let _ = dev.set_light_setting(&g.main_light);
                                for sec in &mut secondary_devs {
                                    let _ = sec.set_light_setting(&g.main_light);
                                }
                            }
                            let _ = dev.set_side_light_setting(&g.side_light);
                            for sec in &mut secondary_devs {
                                let _ = sec.set_side_light_setting(&g.side_light);
                            }
                        }
                    }

                    let elapsed = tick_start.elapsed();
                    if elapsed < frame_interval {
                        thread::sleep(frame_interval - elapsed);
                    }
                }

                thread::sleep(Duration::from_secs(1));
            }
        })
        .expect("Failed to spawn USB hardware worker");
}

/// Spawn a background worker that discovers all connected keyboards (GamaKay, Akko 5075, CM Storm Rapid-i)
/// and keeps `SharedLightingState::connected_keyboards` updated for REST API & Home Assistant.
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
fn boost_keyboard_ambilight(c: Rgb) -> Rgb {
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
