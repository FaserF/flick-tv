//! Native Ambilight (Adalight / WS2812B over USB Serial) & Hybrid Desk Glow Engine.
//!
//! Features:
//! - Direct high-speed serial streaming (Adalight protocol, configurable baud and serial COM port, 8N1).
//! - WS2812B color ordering (configurable `GRB`, `RGB`, `BRG`, etc.).
//! - Fully configurable hardware geometry (custom LED counts for Left, Top, Right, Bottom).
//! - GPU DXGI Desktop Duplication border screen sampling.
//! - Hybrid Desk Glow: extracts bottom screen slice (16 zones) and streams into keyboard key matrix and side lightbars.
//! - Non-blocking, instant-response runtime state (no legacy locks or busy states).
//! - Native Home Assistant MQTT Auto-Discovery entities.

use std::io::Write;
use std::sync::{Arc, RwLock};
use std::thread;
use std::time::{Duration, Instant};

use anyhow::{Context, Result};
use gamakay_protocol::Rgb;
use serialport::SerialPort;
use tracing::{debug, info, warn};
use windows::Win32::Graphics::Direct3D::D3D_DRIVER_TYPE_UNKNOWN;
use windows::Win32::Graphics::Direct3D11::{
    D3D11_CPU_ACCESS_READ, D3D11_MAP_READ, D3D11_MAPPED_SUBRESOURCE, D3D11_SDK_VERSION,
    D3D11_TEXTURE2D_DESC, D3D11_USAGE_STAGING, D3D11CreateDevice, ID3D11Device,
    ID3D11DeviceContext, ID3D11Resource, ID3D11Texture2D,
};
use windows::Win32::Graphics::Dxgi::{
    CreateDXGIFactory1, DXGI_OUTDUPL_FRAME_INFO, IDXGIFactory1, IDXGIOutput1,
    IDXGIOutputDuplication, IDXGIResource,
};
use windows::core::Interface;

use crate::config::AmbilightConfig;

/// Ambilight operating modes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum AmbilightMode {
    /// Screen mirroring via GPU DXGI Desktop Duplication.
    #[default]
    ScreenMirror,
    /// Solid moodlight or custom static color / palette.
    Moodlight,
    /// Animated rainbow wave across the strip.
    Rainbow,
    /// Windows 11 Dynamic Lighting (HID LampArray Named Pipe) mirrored to Ambilight.
    Win11LampArray,
    /// Windows 11 System Accent Color mirrored to Ambilight.
    WinAccent,
    /// WASAPI System Audio Loopback Reactive Spectrum Ambilight.
    AudioRhythm,
    /// Native Arduino FastLED Fire2012 effect (0% PC CPU).
    HwFire,
    /// Native Arduino FastLED Ocean/Pacifica wave (0% PC CPU).
    HwOcean,
    /// Native Arduino FastLED Confetti sparkles (0% PC CPU).
    HwConfetti,
}

impl AmbilightMode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::ScreenMirror => "screen_ambilight",
            Self::Moodlight => "moodlight",
            Self::Rainbow => "rainbow",
            Self::Win11LampArray => "win11_lamparray",
            Self::WinAccent => "win_accent",
            Self::AudioRhythm => "audio_rhythm",
            Self::HwFire => "hw_fire",
            Self::HwOcean => "hw_ocean",
            Self::HwConfetti => "hw_confetti",
        }
    }

    pub fn hw_fx_id(self) -> Option<u8> {
        match self {
            Self::HwFire => Some(1),
            Self::HwOcean => Some(2),
            Self::HwConfetti => Some(3),
            _ => None,
        }
    }

    #[allow(clippy::should_implement_trait)]
    pub fn from_str(s: &str) -> Self {
        match s.trim().to_ascii_lowercase().as_str() {
            "moodlight" | "mood" | "solid" | "static" => Self::Moodlight,
            "rainbow" | "rainbow_wave" => Self::Rainbow,
            "win11_lamparray" | "win11_dynamic_lighting" | "lamparray" | "dynamic_lighting" => {
                Self::Win11LampArray
            }
            "win_accent" | "accent" => Self::WinAccent,
            "audio_rhythm" | "audio" | "music" => Self::AudioRhythm,
            "hw_fire" | "fire" | "fire2012" => Self::HwFire,
            "hw_ocean" | "ocean" | "pacifica" => Self::HwOcean,
            "hw_confetti" | "confetti" => Self::HwConfetti,
            "screen_mirror" | "screen_ambilight" | "ambilight" => Self::ScreenMirror,
            _ => Self::ScreenMirror,
        }
    }
}

/// Shared runtime state for Ambilight.
pub struct AmbilightRuntimeState {
    pub power: bool,
    pub mode: AmbilightMode,
    pub brightness: u8,
    pub gamma: f32,
    pub smoothness: u8,
    pub desk_glow: bool,
    pub case_sync: bool,
    pub case_power: bool,
    pub case_color: Rgb,
    pub moodlight_color: Rgb,
    pub led_colors: Vec<Rgb>,
    pub desk_glow_colors: [Rgb; 16],
    pub identify_until: Option<Instant>,
    pub standby_mode: String,
    pub standby_color: Rgb,
    pub standby_brightness: u8,
    pub standby_timeout_sec: u8,
    pub standby_time_adaptive: bool,
    pub daylight_auto_schedule: bool,
    pub boot_mode: String,
    pub pending_standby_sync: bool,
    pub notify_overlay: Option<(Rgb, Instant, bool)>,
    pub black_bar_removal: bool,
    pub reverse_order: bool,
    pub over_brighten: u8,
    pub luminosity_threshold: u8,
}

impl AmbilightRuntimeState {
    pub fn new(led_count: usize, gamma: f32, smoothness: u8) -> Self {
        Self {
            power: true,
            mode: AmbilightMode::ScreenMirror,
            brightness: 100,
            gamma,
            smoothness,
            desk_glow: true,
            case_sync: true,
            case_power: true,
            case_color: Rgb::new(0, 180, 255),
            moodlight_color: Rgb::new(255, 147, 41), // warm candlelight default
            led_colors: vec![Rgb::BLACK; led_count],
            desk_glow_colors: [Rgb::BLACK; 16],
            identify_until: None,
            standby_mode: String::from("static_color"),
            standby_color: Rgb::new(255, 255, 255),
            standby_brightness: 200,
            standby_timeout_sec: 10,
            standby_time_adaptive: true,
            daylight_auto_schedule: true,
            boot_mode: String::from("off"),
            pending_standby_sync: true,
            notify_overlay: None,
            black_bar_removal: false,
            reverse_order: false,
            over_brighten: 17,
            luminosity_threshold: 2,
        }
    }

    pub fn trigger_identify(&mut self, duration: Duration) {
        self.identify_until = Some(Instant::now() + duration);
    }

    pub fn trigger_notify(&mut self, color: Rgb, duration: Duration, top_only: bool) {
        self.notify_overlay = Some((color, Instant::now() + duration, top_only));
    }
}

#[derive(Debug, Clone, Copy, serde::Serialize)]
pub struct SolarScheduleStatus {
    pub is_daylight: bool,
    pub sunrise_hour: f32,
    pub sunset_hour: f32,
    pub current_hour: f32,
    pub adaptive_standby_brightness: u8,
}

pub fn parse_hex_rgb(hex: &str) -> Option<Rgb> {
    let h = hex.trim().trim_start_matches('#');
    if h.len() != 6 {
        return None;
    }
    let r = u8::from_str_radix(&h[0..2], 16).ok()?;
    let g = u8::from_str_radix(&h[2..4], 16).ok()?;
    let b = u8::from_str_radix(&h[4..6], 16).ok()?;
    Some(Rgb::new(r, g, b))
}

pub fn format_hex_rgb(c: Rgb) -> String {
    format!("#{:02X}{:02X}{:02X}", c.r, c.g, c.b)
}

fn day_of_year(year: u16, month: u16, day: u16) -> u16 {
    let is_leap = (year.is_multiple_of(4) && !year.is_multiple_of(100)) || year.is_multiple_of(400);
    let mdays = [
        31u16,
        if is_leap { 29 } else { 28 },
        31,
        30,
        31,
        30,
        31,
        31,
        30,
        31,
        30,
        31,
    ];
    let m_idx = (month.clamp(1, 12) - 1) as usize;
    let sum: u16 = mdays[..m_idx].iter().sum();
    sum + day.clamp(1, 31)
}

fn local_date_time() -> (u16, u16, u16, u16, u16) {
    #[cfg(windows)]
    {
        use windows::Win32::System::SystemInformation::GetLocalTime;
        let st = unsafe { GetLocalTime() };
        (st.wYear, st.wMonth, st.wDay, st.wHour, st.wMinute)
    }
    #[cfg(not(windows))]
    {
        (2026, 11, 16, 21, 0)
    }
}

/// Approximate Central European (~50°N) sunrise/sunset and time-of-day standby brightness.
pub fn current_solar_schedule(base_standby_bri: u8) -> SolarScheduleStatus {
    let (year, month, day, hour, minute) = local_date_time();
    let doy = day_of_year(year, month, day);
    let angle = 2.0 * std::f32::consts::PI * ((doy as f32) - 172.0) / 365.25;
    let season = angle.cos(); // +1 at summer solstice, -1 at winter solstice

    let sunrise_hour = 6.79 - 1.54 * season;
    let sunset_hour = 18.96 + 2.54 * season;
    let current_hour = hour as f32 + (minute as f32 / 60.0);
    let is_daylight = current_hour >= sunrise_hour && current_hour < sunset_hour;

    // Smooth time-of-day brightness multiplier for disconnect white:
    // 08:00..20:00 -> 100%, 20:00..23:30 -> 100% -> 38%, 23:30..06:00 -> 35%, 06:00..08:00 -> 35% -> 100%
    let mult = if (8.0..20.0).contains(&current_hour) {
        1.0
    } else if (20.0..23.5).contains(&current_hour) {
        let t = (current_hour - 20.0) / 3.5;
        1.0 - 0.62 * t
    } else if !(6.0..23.5).contains(&current_hour) {
        0.35
    } else {
        let t = (current_hour - 6.0) / 2.0;
        0.35 + 0.65 * t
    };

    let adaptive = ((f32::from(base_standby_bri) * mult).round() as i32).clamp(24, 255) as u8;
    SolarScheduleStatus {
        is_daylight,
        sunrise_hour,
        sunset_hour,
        current_hour,
        adaptive_standby_brightness: adaptive,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ActiveViewport {
    pub left: usize,
    pub top: usize,
    pub right: usize,
    pub bottom: usize,
}

/// Detect active non-black image bounds (Prismatik-style independent 4-edge black-bar removal).
///
/// # Safety
/// `ptr` must be valid for reads up to `h * pitch` bytes.
pub unsafe fn detect_active_viewport(
    ptr: *const u8,
    pitch: usize,
    w: usize,
    h: usize,
) -> ActiveViewport {
    if w < 16 || h < 16 {
        return ActiveViewport {
            left: 0,
            top: 0,
            right: w,
            bottom: h,
        };
    }

    let is_lit = |x: usize, y: usize| -> bool {
        let off = y * pitch + x * 4;
        unsafe {
            let b = *ptr.add(off);
            let g = *ptr.add(off + 1);
            let r = *ptr.add(off + 2);
            r.max(g).max(b) > 18
        }
    };

    let probes = [0.12f32, 0.21, 0.30, 0.40, 0.50, 0.60, 0.70, 0.79, 0.88];
    let max_y_scan = (h * 26) / 100;
    let max_x_scan = (w * 26) / 100;

    let mut top = 0usize;
    let mut y = 0usize;
    while y < max_y_scan {
        let hits = probes
            .iter()
            .filter(|&&p| is_lit(((w as f32 * p) as usize).min(w - 1), y))
            .count();
        if hits >= 5 {
            top = y;
            break;
        }
        y += 2;
    }
    if y >= max_y_scan {
        top = 0;
    }

    let mut bottom = h;
    let mut yb = h - 1;
    let min_yb = h.saturating_sub(max_y_scan);
    while yb > min_yb {
        let hits = probes
            .iter()
            .filter(|&&p| is_lit(((w as f32 * p) as usize).min(w - 1), yb))
            .count();
        if hits >= 5 {
            bottom = yb + 1;
            break;
        }
        yb = yb.saturating_sub(2);
    }
    if yb <= min_yb {
        bottom = h;
    }

    let mut left = 0usize;
    let mut x = 0usize;
    while x < max_x_scan {
        let hits = probes
            .iter()
            .filter(|&&p| is_lit(x, ((h as f32 * p) as usize).min(h - 1)))
            .count();
        if hits >= 5 {
            left = x;
            break;
        }
        x += 2;
    }
    if x >= max_x_scan {
        left = 0;
    }

    let mut right = w;
    let mut xr = w - 1;
    let min_xr = w.saturating_sub(max_x_scan);
    while xr > min_xr {
        let hits = probes
            .iter()
            .filter(|&&p| is_lit(xr, ((h as f32 * p) as usize).min(h - 1)))
            .count();
        if hits >= 5 {
            right = xr + 1;
            break;
        }
        xr = xr.saturating_sub(2);
    }
    if xr <= min_xr {
        right = w;
    }

    // Snap tiny (< 2%) margins to edge, and guard against mostly-black screens (e.g. boot/restart spinner)
    if top < h / 50 {
        top = 0;
    }
    if h.saturating_sub(bottom) < h / 50 {
        bottom = h;
    }
    if left < w / 50 {
        left = 0;
    }
    if w.saturating_sub(right) < w / 50 {
        right = w;
    }
    if right <= left + (w * 52) / 100 || bottom <= top + (h * 48) / 100 {
        return ActiveViewport {
            left: 0,
            top: 0,
            right: w,
            bottom: h,
        };
    }

    ActiveViewport {
        left,
        top,
        right,
        bottom,
    }
}

/// Sample monitor border zones and bottom desk-glow region from mapped screen BGRA memory
/// using Prismatik-style rectangular area averaging inside the active viewport.
///
/// # Safety
/// `ptr` must be valid for reads up to `h * pitch` bytes.
#[allow(clippy::too_many_arguments)]
pub unsafe fn sample_display_edges_and_desk_glow(
    ptr: *const u8,
    pitch: usize,
    w: usize,
    h: usize,
    left_count: usize,
    top_count: usize,
    right_count: usize,
    out_leds: &mut [Rgb],
    out_desk_glow: &mut [Rgb; 16],
) {
    let vp = unsafe { detect_active_viewport(ptr, pitch, w, h) };
    unsafe {
        sample_display_edges_with_viewport(
            ptr,
            pitch,
            w,
            h,
            vp,
            left_count,
            top_count,
            right_count,
            out_leds,
            out_desk_glow,
        );
    }
}

/// Sample rectangular edge zones using an explicit active viewport.
///
/// # Safety
/// `ptr` must be valid for reads up to `h * pitch` bytes.
#[allow(clippy::too_many_arguments)]
pub unsafe fn sample_display_edges_with_viewport(
    ptr: *const u8,
    pitch: usize,
    w: usize,
    h: usize,
    vp: ActiveViewport,
    left_count: usize,
    top_count: usize,
    right_count: usize,
    out_leds: &mut [Rgb],
    out_desk_glow: &mut [Rgb; 16],
) {
    if w == 0 || h == 0 || out_leds.is_empty() {
        return;
    }

    let vp_l = vp.left.min(w - 1);
    let vp_r = vp.right.clamp(vp_l + 1, w);
    let vp_t = vp.top.min(h - 1);
    let vp_b = vp.bottom.clamp(vp_t + 1, h);
    let aw = vp_r - vp_l;
    let ah = vp_b - vp_t;

    let sample_rect_avg = |x0: usize, y0: usize, x1: usize, y1: usize| -> Rgb {
        let sx0 = x0.min(w - 1);
        let sy0 = y0.min(h - 1);
        let sx1 = x1.clamp(sx0 + 1, w);
        let sy1 = y1.clamp(sy0 + 1, h);
        let step_x = ((sx1 - sx0) / 10).max(1);
        let step_y = ((sy1 - sy0) / 10).max(1);

        // Philips Ambilight Vivid Chroma-Weighted Sampling:
        // Saturated edge colors get up to 4x weight vs dull grey/black/white background pixels.
        let mut sum_r = 0u64;
        let mut sum_g = 0u64;
        let mut sum_b = 0u64;
        let mut weight_sum = 0u64;

        let mut y = sy0;
        while y < sy1 {
            let row_off = y * pitch;
            let mut x = sx0;
            while x < sx1 {
                let off = row_off + x * 4;
                let (b, g, r) = unsafe {
                    (
                        u32::from(*ptr.add(off)),
                        u32::from(*ptr.add(off + 1)),
                        u32::from(*ptr.add(off + 2)),
                    )
                };
                let max_c = r.max(g).max(b);
                let min_c = r.min(g).min(b);
                let chroma = max_c - min_c;
                let weight = u64::from(1 + (chroma * 3) / 255);
                sum_r += u64::from(r) * weight;
                sum_g += u64::from(g) * weight;
                sum_b += u64::from(b) * weight;
                weight_sum += weight;
                x += step_x;
            }
            y += step_y;
        }

        let r = sum_r.checked_div(weight_sum).unwrap_or(0) as u8;
        let g = sum_g.checked_div(weight_sum).unwrap_or(0) as u8;
        let b = sum_b.checked_div(weight_sum).unwrap_or(0) as u8;

        if r <= 6 && g <= 6 && b <= 6 {
            Rgb::BLACK
        } else {
            Rgb::new(r, g, b)
        }
    };

    let depth_x = (aw / 10).max(8);
    let depth_y = (ah / 10).max(8);
    let mut led_idx = 0;

    // 1. Left LEDs (bottom to top)
    for i in 0..left_count {
        if led_idx >= out_leds.len() {
            break;
        }
        let y_bot = vp_b - (i * ah) / left_count.max(1);
        let y_top = vp_b - ((i + 1) * ah) / left_count.max(1);
        out_leds[led_idx] = sample_rect_avg(vp_l, y_top, vp_l + depth_x, y_bot);
        led_idx += 1;
    }

    // 2. Top LEDs (left to right)
    for i in 0..top_count {
        if led_idx >= out_leds.len() {
            break;
        }
        let x0 = vp_l + (i * aw) / top_count.max(1);
        let x1 = vp_l + ((i + 1) * aw) / top_count.max(1);
        out_leds[led_idx] = sample_rect_avg(x0, vp_t, x1, vp_t + depth_y);
        led_idx += 1;
    }

    // 3. Right LEDs (top to bottom)
    for i in 0..right_count {
        if led_idx >= out_leds.len() {
            break;
        }
        let y0 = vp_t + (i * ah) / right_count.max(1);
        let y1 = vp_t + ((i + 1) * ah) / right_count.max(1);
        out_leds[led_idx] = sample_rect_avg(vp_r.saturating_sub(depth_x), y0, vp_r, y1);
        led_idx += 1;
    }

    // 4. Desk Glow (16 rectangular columns along bottom screen area, skipping thin bottom taskbar)
    let glow_y1 = if ah >= 120 {
        vp_b.saturating_sub((ah * 4) / 100)
    } else {
        vp_b
    };
    let glow_y0 = if ah >= 120 {
        vp_b.saturating_sub((ah * 18) / 100).min(glow_y1.saturating_sub(8))
    } else {
        vp_b.saturating_sub(depth_y)
    };
    for (col, out_px) in out_desk_glow.iter_mut().enumerate() {
        let x0 = vp_l + (col * aw) / 16;
        let x1 = vp_l + ((col + 1) * aw) / 16;
        *out_px = sample_rect_avg(x0, glow_y0, x1, glow_y1);
    }
}

/// Smooth temporal tracker for Prismatik-style black-bar viewport bounds.
#[derive(Default)]
struct BorderTracker {
    current: Option<[f32; 4]>,
    shrink_hold: [u8; 4],
}

impl BorderTracker {
    fn update(&mut self, detected: ActiveViewport, w: usize, h: usize) -> ActiveViewport {
        const SHRINK_DEBOUNCE_FRAMES: u8 = 10;
        let target = [
            detected.left as f32,
            detected.top as f32,
            detected.right as f32,
            detected.bottom as f32,
        ];
        let cur = match self.current {
            Some(mut c) => {
                // Fast expansion when content reaches edges; debounced smooth shrink when entering black bars
                for idx in 0..4 {
                    let is_expanding = if idx < 2 {
                        target[idx] < c[idx] - 2.0
                    } else {
                        target[idx] > c[idx] + 2.0
                    };
                    let is_shrinking = if idx < 2 {
                        target[idx] > c[idx] + 2.0
                    } else {
                        target[idx] < c[idx] - 2.0
                    };

                    if is_expanding {
                        self.shrink_hold[idx] = 0;
                        c[idx] += 0.45 * (target[idx] - c[idx]);
                    } else if is_shrinking {
                        self.shrink_hold[idx] = self.shrink_hold[idx].saturating_add(1);
                        if self.shrink_hold[idx] >= SHRINK_DEBOUNCE_FRAMES {
                            c[idx] += 0.16 * (target[idx] - c[idx]);
                        }
                    } else {
                        self.shrink_hold[idx] = 0;
                        c[idx] += 0.25 * (target[idx] - c[idx]);
                    }
                }
                c
            }
            None => target,
        };
        self.current = Some(cur);
        ActiveViewport {
            left: (cur[0].round() as usize).min(w.saturating_sub(1)),
            top: (cur[1].round() as usize).min(h.saturating_sub(1)),
            right: (cur[2].round() as usize).clamp(1, w),
            bottom: (cur[3].round() as usize).clamp(1, h),
        }
    }
}

/// GPU Desktop Duplication DXGI capture engine for high-speed screen sampling.
struct DxgiScreenCapture {
    device: ID3D11Device,
    context: ID3D11DeviceContext,
    duplication: IDXGIOutputDuplication,
    staging: Option<(ID3D11Texture2D, u32, u32)>,
    border_tracker: BorderTracker,
}

impl DxgiScreenCapture {
    fn try_new() -> Option<Self> {
        unsafe {
            let factory: IDXGIFactory1 = CreateDXGIFactory1().ok()?;
            let mut i = 0;
            while let Ok(adapter) = factory.EnumAdapters1(i) {
                let mut j = 0;
                while let Ok(output) = adapter.EnumOutputs(j) {
                    if let Ok(desc) = output.GetDesc()
                        && desc.AttachedToDesktop.as_bool()
                    {
                        let mut device: Option<ID3D11Device> = None;
                        let mut context: Option<ID3D11DeviceContext> = None;
                        if D3D11CreateDevice(
                            &adapter,
                            D3D_DRIVER_TYPE_UNKNOWN,
                            Default::default(),
                            Default::default(),
                            None,
                            D3D11_SDK_VERSION,
                            Some(&mut device),
                            None,
                            Some(&mut context),
                        )
                        .is_ok()
                            && let Some(device) = device
                            && let Some(context) = context
                            && let Ok(output1) = output.cast::<IDXGIOutput1>()
                        {
                            match output1.DuplicateOutput(&device) {
                                Ok(duplication) => {
                                    info!(
                                        adapter = i,
                                        output = j,
                                        "DXGI Desktop Duplication initialized"
                                    );
                                    return Some(Self {
                                        device,
                                        context,
                                        duplication,
                                        staging: None,
                                        border_tracker: BorderTracker::default(),
                                    });
                                }
                                Err(e) => {
                                    warn!(adapter = i, output = j, error = %e, "DXGI DuplicateOutput failed; using GDI StretchBlt fallback");
                                }
                            }
                        }
                    }
                    j += 1;
                }
                i += 1;
            }
            None
        }
    }

    fn capture_edges_and_glow(
        &mut self,
        left_count: usize,
        top_count: usize,
        right_count: usize,
        out_leds: &mut [Rgb],
        out_desk_glow: &mut [Rgb; 16],
        black_bar_removal: bool,
    ) -> bool {
        unsafe {
            let mut frame_info = DXGI_OUTDUPL_FRAME_INFO::default();
            let mut desktop_res: Option<IDXGIResource> = None;
            let res = self
                .duplication
                .AcquireNextFrame(16, &mut frame_info, &mut desktop_res);
            if let Err(ref e) = res {
                // If timeout (0x887A0027 DXGI_ERROR_WAIT_TIMEOUT), screen didn't change: retain previous colors
                if e.code().0 == 0x887A0027u32 as i32 {
                    return true;
                }
                return false;
            }

            let Some(res) = desktop_res else {
                let _ = self.duplication.ReleaseFrame();
                return true;
            };

            // If LastPresentTime == 0, only the pointer/cursor changed (no new desktop image was presented).
            // Retain the previous LED colors instead of sampling a potentially unpresented/blank surface.
            if frame_info.LastPresentTime == 0 {
                let _ = self.duplication.ReleaseFrame();
                return true;
            }

            let mut captured = false;
            if let Ok(src_tex) = res.cast::<ID3D11Texture2D>() {
                let mut desc = D3D11_TEXTURE2D_DESC::default();
                src_tex.GetDesc(&mut desc);
                let w = desc.Width.max(1);
                let h = desc.Height.max(1);

                let recreate = self
                    .staging
                    .as_ref()
                    .is_none_or(|(_, sw, sh)| *sw != w || *sh != h);
                if recreate {
                    info!(
                        width = w,
                        height = h,
                        dxgi_format = desc.Format.0,
                        "DXGI staging texture created"
                    );
                    let mut st_desc = desc;
                    st_desc.Usage = D3D11_USAGE_STAGING;
                    st_desc.BindFlags = 0;
                    st_desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ.0 as u32;
                    st_desc.MiscFlags = 0;
                    let mut tex_out: Option<ID3D11Texture2D> = None;
                    if self
                        .device
                        .CreateTexture2D(&st_desc, None, Some(&mut tex_out))
                        .is_ok()
                        && let Some(t) = tex_out
                    {
                        self.staging = Some((t, w, h));
                    }
                }

                if let Some((ref staging_tex, sw, sh)) = self.staging
                    && let (Ok(dst_res), Ok(src_res)) = (
                        staging_tex.cast::<ID3D11Resource>(),
                        src_tex.cast::<ID3D11Resource>(),
                    )
                {
                    self.context.CopyResource(&dst_res, &src_res);
                    let mut mapped = D3D11_MAPPED_SUBRESOURCE::default();
                    if self
                        .context
                        .Map(&dst_res, 0, D3D11_MAP_READ, 0, Some(&mut mapped))
                        .is_ok()
                    {
                        let ptr = mapped.pData as *const u8;
                        let pitch = mapped.RowPitch as usize;
                        let smooth_vp = if black_bar_removal {
                            let raw_vp =
                                detect_active_viewport(ptr, pitch, sw as usize, sh as usize);
                            self.border_tracker.update(raw_vp, sw as usize, sh as usize)
                        } else {
                            ActiveViewport {
                                left: 0,
                                top: 0,
                                right: sw as usize,
                                bottom: sh as usize,
                            }
                        };

                        sample_display_edges_with_viewport(
                            ptr,
                            pitch,
                            sw as usize,
                            sh as usize,
                            smooth_vp,
                            left_count,
                            top_count,
                            right_count,
                            out_leds,
                            out_desk_glow,
                        );

                        self.context.Unmap(&dst_res, 0);
                        captured = true;
                    }
                }
            }

            let _ = self.duplication.ReleaseFrame();
            captured
        }
    }
}

/// Reliable Win32 GDI `StretchBlt` downscaled screen capture fallback (`320×90` BGRA DIB).
/// Works across all Windows 11 sessions even when DXGI `DuplicateOutput` is unavailable.
struct GdiScreenCapture {
    w: usize,
    h: usize,
    bits: *mut u8,
    mem_dc: windows::Win32::Graphics::Gdi::HDC,
    bmp: windows::Win32::Graphics::Gdi::HBITMAP,
    border_tracker: BorderTracker,
}

unsafe impl Send for GdiScreenCapture {}

impl GdiScreenCapture {
    fn is_secure_desktop_active(&self) -> bool {
        is_secure_desktop_active()
    }
    fn try_new() -> Option<Self> {
        use windows::Win32::Graphics::Gdi::{
            BI_RGB, BITMAPINFO, BITMAPINFOHEADER, COLORONCOLOR, CreateCompatibleDC,
            CreateDIBSection, DIB_RGB_COLORS, DeleteDC, GetDC, ReleaseDC, SelectObject,
            SetStretchBltMode,
        };
        unsafe {
            let w = 320usize;
            let h = 90usize;
            let screen_dc = GetDC(None);
            if screen_dc.is_invalid() {
                return None;
            }
            let mem_dc = CreateCompatibleDC(Some(screen_dc));
            if mem_dc.is_invalid() {
                ReleaseDC(None, screen_dc);
                return None;
            }
            let bmi = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                    biWidth: w as i32,
                    biHeight: -(h as i32), // top-down DIB
                    biPlanes: 1,
                    biBitCount: 32,
                    biCompression: BI_RGB.0,
                    ..Default::default()
                },
                ..Default::default()
            };
            let mut bits_ptr: *mut std::ffi::c_void = std::ptr::null_mut();
            let bmp = match CreateDIBSection(
                Some(mem_dc),
                &bmi,
                DIB_RGB_COLORS,
                &mut bits_ptr,
                None,
                0,
            ) {
                Ok(b) if !b.is_invalid() && !bits_ptr.is_null() => b,
                _ => {
                    let _ = DeleteDC(mem_dc);
                    ReleaseDC(None, screen_dc);
                    return None;
                }
            };
            SelectObject(mem_dc, bmp.into());
            SetStretchBltMode(mem_dc, COLORONCOLOR);
            ReleaseDC(None, screen_dc);
            info!("GDI StretchBlt screen capture (320x90) initialized as fallback");
            Some(Self {
                w,
                h,
                bits: bits_ptr as *mut u8,
                mem_dc,
                bmp,
                border_tracker: BorderTracker::default(),
            })
        }
    }

    fn capture_edges_and_glow(
        &mut self,
        left_count: usize,
        top_count: usize,
        right_count: usize,
        out_leds: &mut [Rgb],
        out_desk_glow: &mut [Rgb; 16],
        black_bar_removal: bool,
    ) -> bool {
        if self.is_secure_desktop_active() {
            return false;
        }
        use windows::Win32::Graphics::Gdi::{GetDC, ReleaseDC, SRCCOPY, StretchBlt};
        use windows::Win32::UI::WindowsAndMessaging::{GetSystemMetrics, SM_CXSCREEN, SM_CYSCREEN};
        unsafe {
            let sw = GetSystemMetrics(SM_CXSCREEN).max(1);
            let sh = GetSystemMetrics(SM_CYSCREEN).max(1);
            let screen_dc = GetDC(None);
            if screen_dc.is_invalid() {
                return false;
            }
            let ok = StretchBlt(
                self.mem_dc,
                0,
                0,
                self.w as i32,
                self.h as i32,
                Some(screen_dc),
                0,
                0,
                sw,
                sh,
                SRCCOPY,
            )
            .as_bool();
            ReleaseDC(None, screen_dc);
            if !ok {
                return false;
            }

            let pitch = self.w * 4;
            let smooth_vp = if black_bar_removal {
                let raw_vp = detect_active_viewport(self.bits, pitch, self.w, self.h);
                self.border_tracker.update(raw_vp, self.w, self.h)
            } else {
                ActiveViewport {
                    left: 0,
                    top: 0,
                    right: self.w,
                    bottom: self.h,
                }
            };

            sample_display_edges_with_viewport(
                self.bits,
                pitch,
                self.w,
                self.h,
                smooth_vp,
                left_count,
                top_count,
                right_count,
                out_leds,
                out_desk_glow,
            );
            true
        }
    }
}

impl Drop for GdiScreenCapture {
    fn drop(&mut self) {
        unsafe {
            let _ = windows::Win32::Graphics::Gdi::DeleteObject(self.bmp.into());
            let _ = windows::Win32::Graphics::Gdi::DeleteDC(self.mem_dc);
        }
    }
}

/// Adalight serial port streamer for WS2812B.
pub struct AdalightStreamer {
    port_name: String,
    baud_rate: u32,
    led_count: usize,
    color_order: String,
    port: Option<Box<dyn SerialPort>>,
    last_connect_try: Instant,
    warmup_until: Instant,
    last_tx_frame: Vec<u8>,
    last_tx_time: Instant,
}

impl AdalightStreamer {
    pub fn new(port_name: &str, baud_rate: u32, led_count: usize, color_order: &str) -> Self {
        Self {
            port_name: port_name.to_string(),
            baud_rate,
            led_count,
            color_order: color_order.to_ascii_uppercase(),
            port: None,
            last_connect_try: Instant::now() - Duration::from_secs(10),
            warmup_until: Instant::now(),
            last_tx_frame: Vec::new(),
            last_tx_time: Instant::now() - Duration::from_secs(1),
        }
    }

    pub fn try_connect(&mut self) -> Result<()> {
        if self.last_connect_try.elapsed() < Duration::from_secs(3) {
            return Err(anyhow::anyhow!("Connection attempt throttled"));
        }
        self.last_connect_try = Instant::now();

        debug!(
            "Connecting to Ambilight serial port {} at {} baud...",
            self.port_name, self.baud_rate
        );
        let mut port = serialport::new(&self.port_name, self.baud_rate)
            .timeout(Duration::from_millis(150))
            .open()
            .with_context(|| format!("Failed to open serial port {}", self.port_name))?;
        let _ = port.write_data_terminal_ready(false);
        let _ = port.write_request_to_send(false);
        self.port = Some(port);
        // Arduino Nano resets via DTR on serial open (~1.5s Optiboot bootloader);
        // wait before streaming Adalight/Odc packets so bootloader doesn't desync LEDs.
        self.warmup_until = Instant::now() + Duration::from_millis(1800);
        self.last_tx_frame.clear();
        info!(
            "Ambilight serial port {} connected successfully.",
            self.port_name
        );
        Ok(())
    }

    /// Encode and transmit a frame using the Adalight protocol.
    ///
    /// Header: `['A', 'd', 'a', hi, lo, check]`
    /// Checksum: `hi ^ lo ^ 0x55`
    pub fn send_frame(&mut self, leds: &[Rgb], brightness_pct: u8, gamma: f32) -> Result<()> {
        if self.port.is_none() && self.try_connect().is_err() {
            return Ok(());
        }
        if Instant::now() < self.warmup_until {
            return Ok(());
        }

        let num_leds = self.led_count.min(leds.len());
        let count_m1 = (num_leds.saturating_sub(1)) as u16;
        let hi = ((count_m1 >> 8) & 0xFF) as u8;
        let lo = (count_m1 & 0xFF) as u8;
        let check = hi ^ lo ^ 0x55;

        // Construct frame: 6 header bytes + (num_leds * 3) payload bytes
        let mut frame = Vec::with_capacity(6 + num_leds * 3);
        frame.extend_from_slice(&[b'A', b'd', b'a', hi, lo, check]);

        let b_scale = brightness_pct as f32 / 100.0;
        let g_exp = gamma.clamp(0.1, 10.0);

        for rgb in leds.iter().take(num_leds) {
            let r_lin = (rgb.r as f32 / 255.0).powf(g_exp) * b_scale;
            let g_lin = (rgb.g as f32 / 255.0).powf(g_exp) * b_scale;
            let b_lin = (rgb.b as f32 / 255.0).powf(g_exp) * b_scale;

            let r_out = (r_lin * 255.0).clamp(0.0, 255.0) as u8;
            let g_out = (g_lin * 255.0).clamp(0.0, 255.0) as u8;
            let b_out = (b_lin * 255.0).clamp(0.0, 255.0) as u8;

            match self.color_order.as_str() {
                "GRB" => frame.extend_from_slice(&[g_out, r_out, b_out]),
                "BRG" => frame.extend_from_slice(&[b_out, r_out, g_out]),
                "BGR" => frame.extend_from_slice(&[b_out, g_out, r_out]),
                "RBG" => frame.extend_from_slice(&[r_out, b_out, g_out]),
                _ => frame.extend_from_slice(&[r_out, g_out, b_out]),
            }
        }

        if frame == self.last_tx_frame && self.last_tx_time.elapsed() < Duration::from_millis(250) {
            return Ok(());
        }

        if let Some(ref mut p) = self.port
            && let Err(e) = p.write_all(&frame)
        {
            warn!("Ambilight serial write error: {e}. Reconnecting on next frame.");
            self.port = None;
            self.last_tx_frame.clear();
        } else if self.port.is_some() {
            self.last_tx_frame = frame;
            self.last_tx_time = Instant::now();
        }

        Ok(())
    }

    /// Transmit an OmniDesk Control (`Odc`) command packet to the Arduino firmware.
    pub fn send_odc(&mut self, cmd: u8, p1: u8, p2: u8, p3: u8) {
        if self.port.is_none() && self.try_connect().is_err() {
            return;
        }
        if Instant::now() < self.warmup_until {
            return;
        }
        let chk = cmd ^ p1 ^ p2 ^ p3 ^ 0xA5;
        let pkt = [b'O', b'd', b'c', cmd, p1, p2, p3, chk];
        if let Some(ref mut p) = self.port
            && let Err(e) = p.write_all(&pkt)
        {
            warn!("Ambilight Odc write error: {e}");
            self.port = None;
        }
    }
}

/// Spawn the unified Ambilight worker thread that acquires DXGI screen frames,
/// feeds the WS2812B strip over the configured serial port at 60 FPS, and populates the Hybrid Desk Glow buffer.
pub fn spawn_ambilight_worker(
    cfg: AmbilightConfig,
    idle_off_minutes: u32,
    state: Arc<RwLock<AmbilightRuntimeState>>,
    lighting_state: Arc<RwLock<crate::lighting_bridge::SharedLightingState>>,
) {
    if !cfg.enabled {
        info!("Ambilight worker disabled in configuration");
        return;
    }

    thread::Builder::new()
        .name("ambilight-worker".into())
        .spawn(move || {
            let mut streamer = AdalightStreamer::new(
                &cfg.serial_port,
                cfg.baud_rate,
                cfg.led_count,
                &cfg.color_order,
            );
            let _ = streamer.try_connect();

            let mut dxgi: Option<DxgiScreenCapture> = None;
            let mut gdi: Option<GdiScreenCapture> = None;
            let mut audio_vis: Option<crate::lighting_bridge::WasapiAudioVisualizer> = None;
            let frame_duration = Duration::from_millis(16); // ~60 Hz
            let anim_epoch = Instant::now();
            let mut accent_cache = crate::lighting_bridge::read_windows_accent_color();
            let mut last_accent_poll = Instant::now();
            let mut last_hw_fx: Option<(u8, u8)> = None;
            let mut smoothed_colors = vec![Rgb::BLACK; cfg.led_count];
            let mut raw_sampled_leds = vec![Rgb::BLACK; cfg.led_count];
            let mut raw_desk_glow = [Rgb::BLACK; 16];
            let mut last_case_update = Instant::now();
            let mut last_case_rgb = Rgb::BLACK;
            let mut last_dxgi_try = Instant::now() - Duration::from_secs(10);

            // Sync standby and solar schedule settings from omnidesk.toml into runtime state
            let initial_solar = current_solar_schedule(cfg.standby_brightness);
            if let Ok(mut s) = state.write() {
                s.standby_mode = cfg.standby_mode.clone();
                s.standby_color =
                    parse_hex_rgb(&cfg.standby_color).unwrap_or(Rgb::new(255, 255, 255));
                s.standby_brightness = cfg.standby_brightness;
                s.standby_timeout_sec = cfg.standby_timeout_sec.max(1);
                s.standby_time_adaptive = cfg.standby_time_adaptive;
                s.daylight_auto_schedule = cfg.daylight_auto_schedule;
                s.boot_mode = cfg.boot_mode.clone();
                s.reverse_order = cfg.reverse_order;
                s.over_brighten = cfg.over_brighten;
                s.luminosity_threshold = cfg.luminosity_threshold;
                s.pending_standby_sync = true;
                if cfg.daylight_auto_schedule {
                    s.power = !initial_solar.is_daylight;
                }
            }
            let mut last_solar_check = Instant::now();
            let mut last_is_daylight = initial_solar.is_daylight;
            let mut last_synced_sb_bri: Option<u8> = None;
            let mut capture_blocked_since: Option<Instant> = None;
            let mut was_idle = false;
            // Always start at 0% and fade in smoothly after Arduino bootloader warmup
            let mut smooth_brightness: f32 = 0.0;

            loop {
                let start_time = Instant::now();
                let check_solar_now = last_solar_check.elapsed() >= Duration::from_secs(10);
                if check_solar_now {
                    last_solar_check = Instant::now();
                }

                let (
                    power,
                    mode,
                    brightness,
                    gamma,
                    smoothness,
                    case_sync,
                    case_power,
                    moodlight_color,
                    identify_active,
                    standby_sync_payload,
                    notify_active,
                    black_bar_removal,
                    reverse_order,
                    over_brighten,
                    luminosity_threshold,
                ) = {
                    let mut s = state.write().expect("ambilight state lock");
                    let solar = current_solar_schedule(s.standby_brightness);
                    if check_solar_now {
                        if s.daylight_auto_schedule && solar.is_daylight != last_is_daylight {
                            s.power = !solar.is_daylight;
                        }
                        last_is_daylight = solar.is_daylight;
                    }
                    let effective_sb_bri = if s.standby_time_adaptive {
                        solar.adaptive_standby_brightness
                    } else {
                        s.standby_brightness
                    };
                    let adaptive_bri_changed =
                        s.standby_time_adaptive && last_synced_sb_bri != Some(effective_sb_bri);

                    let identifying = s.identify_until.is_some_and(|until| Instant::now() < until);
                    let standby_sync_payload = if s.pending_standby_sync || adaptive_bri_changed {
                        s.pending_standby_sync = false;
                        last_synced_sb_bri = Some(effective_sb_bri);
                        Some((
                            s.standby_mode.clone(),
                            s.standby_color,
                            effective_sb_bri,
                            s.standby_timeout_sec.max(1),
                            s.boot_mode.clone(),
                        ))
                    } else {
                        None
                    };
                    let notify_active = s.notify_overlay.and_then(|(c, until, top_only)| {
                        if Instant::now() < until {
                            Some((c, until, top_only))
                        } else {
                            None
                        }
                    });
                    if notify_active.is_none() {
                        s.notify_overlay = None;
                    }
                    let black_bar_removal = s.black_bar_removal;
                    let reverse_order = s.reverse_order;
                    let over_brighten = s.over_brighten;
                    let luminosity_threshold = s.luminosity_threshold;
                    (
                        s.power,
                        s.mode,
                        s.brightness,
                        s.gamma,
                        s.smoothness,
                        s.case_sync,
                        s.case_power,
                        s.moodlight_color,
                        identifying,
                        standby_sync_payload,
                        notify_active,
                        black_bar_removal,
                        reverse_order,
                        over_brighten,
                        luminosity_threshold,
                    )
                };

                let idle_active = crate::windows_pc::is_user_idle(idle_off_minutes);
                if idle_active != was_idle {
                    if idle_active {
                        info!(
                            idle_off_minutes,
                            "User idle — auto-off Ambilight & PC Case LEDs until next input"
                        );
                    } else {
                        info!("User activity detected — waking Ambilight & PC Case LEDs");
                        last_case_rgb = Rgb::BLACK;
                        last_case_update = Instant::now() - Duration::from_secs(10);
                    }
                    was_idle = idle_active;
                }
                let power = power && !idle_active;
                let case_power = case_power && !idle_active;

                if let Some((sb_mode, sb_color, sb_bri, sb_timeout, boot_mode)) =
                    standby_sync_payload
                {
                    let map_mode = |m: &str| -> u8 {
                        match m {
                            "warm_ambient" => 1,
                            "breathing" => 2,
                            "rainbow" => 3,
                            "static_color" => 4,
                            "fire" => 5,
                            "ocean" => 6,
                            "confetti" => 7,
                            _ => 0,
                        }
                    };
                    let sb_id = map_mode(&sb_mode);
                    let boot_id = map_mode(&boot_mode);
                    streamer.send_odc(2, sb_id, 140, sb_bri);
                    streamer.send_odc(4, sb_color.r, sb_color.g, sb_color.b);
                    streamer.send_odc(5, sb_timeout, 0, 0);
                    streamer.send_odc(6, boot_id, 0, 0);
                }

                let target_bri = if power { f32::from(brightness) } else { 0.0 };
                smooth_brightness += (target_bri - smooth_brightness) * 0.09;
                if (target_bri - smooth_brightness).abs() < 0.35 {
                    smooth_brightness = target_bri;
                }
                let effective_bri_pct = smooth_brightness.round().clamp(0.0, 100.0) as u8;

                if identify_active {
                    last_hw_fx = None;
                    // Visual identification: pulsating rainbow wave across the strip
                    let t = anim_epoch.elapsed().as_secs_f32() * 6.0;
                    for (i, c) in smoothed_colors.iter_mut().enumerate() {
                        let phase = t + (i as f32 * 0.12);
                        let r = ((phase.sin() * 0.5 + 0.5) * 255.0) as u8;
                        let g = (((phase + 2.09).sin() * 0.5 + 0.5) * 255.0) as u8;
                        let b = (((phase + 4.18).sin() * 0.5 + 0.5) * 255.0) as u8;
                        *c = Rgb::new(r, g, b);
                    }
                    let _ = streamer.send_frame(&smoothed_colors, 100, 1.0);
                } else if !power {
                    if last_hw_fx.is_some() {
                        streamer.send_odc(1, 0, 0, 0);
                        last_hw_fx = None;
                    }
                    // Smooth fade-out on Power Off
                    for c in &mut smoothed_colors {
                        c.r = (f32::from(c.r) * 0.88).floor() as u8;
                        c.g = (f32::from(c.g) * 0.88).floor() as u8;
                        c.b = (f32::from(c.b) * 0.88).floor() as u8;
                    }
                    let _ = streamer.send_frame(&smoothed_colors, effective_bri_pct, gamma);
                } else if let Some(fx_id) = mode.hw_fx_id() {
                    let bri_u8 = ((u16::from(effective_bri_pct) * 255) / 100) as u8;
                    if last_hw_fx != Some((fx_id, bri_u8)) {
                        streamer.send_odc(1, fx_id, bri_u8, 140);
                        last_hw_fx = Some((fx_id, bri_u8));
                    }
                    // Populate keyboard desk_glow_colors for hardware-offloaded Arduino effects
                    let t = anim_epoch.elapsed().as_secs_f32();
                    if let Ok(mut s) = state.write() {
                        for (col, g_px) in s.desk_glow_colors.iter_mut().enumerate() {
                            let p = t * 2.2 + (col as f32 * 0.45);
                            *g_px = match mode {
                                AmbilightMode::HwFire => Rgb::new(
                                    (210.0 + 45.0 * p.sin()) as u8,
                                    (55.0 + 50.0 * (p * 1.3).sin().abs()) as u8,
                                    (8.0 + 14.0 * (p * 0.7).cos().abs()) as u8,
                                ),
                                AmbilightMode::HwOcean => Rgb::new(
                                    (10.0 + 25.0 * p.sin().abs()) as u8,
                                    (120.0 + 80.0 * (p * 0.9).sin()) as u8,
                                    (190.0 + 65.0 * (p * 0.7).cos()) as u8,
                                ),
                                _ => Rgb::new(
                                    ((p.sin() * 0.5 + 0.5) * 255.0) as u8,
                                    (((p + 2.09).sin() * 0.5 + 0.5) * 255.0) as u8,
                                    (((p + 4.18).sin() * 0.5 + 0.5) * 255.0) as u8,
                                ),
                            };
                        }
                    }
                } else {
                    if last_hw_fx.is_some() {
                        streamer.send_odc(1, 0, 0, 0);
                        last_hw_fx = None;
                    }
                    if last_accent_poll.elapsed() >= Duration::from_secs(2) {
                        accent_cache = crate::lighting_bridge::read_windows_accent_color();
                        last_accent_poll = Instant::now();
                    }

                    let target_colors = match mode {
                        AmbilightMode::ScreenMirror => {
                            let now = Instant::now();
                            let mut ok = false;
                            if !is_secure_desktop_active() {
                                if dxgi.is_none()
                                    && now.duration_since(last_dxgi_try)
                                        >= Duration::from_millis(if gdi.is_some() { 5000 } else { 1000 })
                                {
                                    last_dxgi_try = now;
                                    dxgi = DxgiScreenCapture::try_new();
                                    if dxgi.is_some() {
                                        gdi = None;
                                    } else if gdi.is_none() {
                                        gdi = GdiScreenCapture::try_new();
                                    }
                                }
                                if let Some(ref mut cap) = dxgi {
                                    if cap.capture_edges_and_glow(
                                        cfg.left_count,
                                        cfg.top_count,
                                        cfg.right_count,
                                        &mut raw_sampled_leds,
                                        &mut raw_desk_glow,
                                        black_bar_removal,
                                    ) {
                                        ok = true;
                                    } else {
                                        dxgi = None;
                                        last_dxgi_try = now;
                                        if gdi.is_none() {
                                            gdi = GdiScreenCapture::try_new();
                                        }
                                    }
                                }
                                if !ok && let Some(ref mut cap) = gdi {
                                    if cap.capture_edges_and_glow(
                                        cfg.left_count,
                                        cfg.top_count,
                                        cfg.right_count,
                                        &mut raw_sampled_leds,
                                        &mut raw_desk_glow,
                                        black_bar_removal,
                                    ) {
                                        ok = true;
                                    } else {
                                        gdi = None;
                                    }
                                }
                            }

                            if ok {
                                capture_blocked_since = None;
                                let processed = post_process_sampled_leds(
                                    &raw_sampled_leds,
                                    reverse_order,
                                    over_brighten,
                                    luminosity_threshold,
                                );
                                if let Ok(mut s) = state.write() {
                                    s.led_colors.copy_from_slice(&processed);
                                    s.desk_glow_colors.copy_from_slice(&raw_desk_glow);
                                }
                                processed
                            } else {
                                // Secure Desktop (UAC prompt) or Lock Screen blocks DXGI/GDI capture.
                                // Hold the last frame seamlessly during short UAC prompts (<5s),
                                // then gently dim down if the screen remains locked longer.
                                let blocked_for = capture_blocked_since
                                    .get_or_insert_with(Instant::now)
                                    .elapsed();
                                if blocked_for < Duration::from_secs(5) {
                                    smoothed_colors.clone()
                                } else {
                                    vec![Rgb::BLACK; cfg.led_count]
                                }
                            }
                        }
                        AmbilightMode::Moodlight => {
                            let out = vec![moodlight_color; cfg.led_count];
                            if let Ok(mut s) = state.write() {
                                s.desk_glow_colors.fill(moodlight_color);
                                s.led_colors.copy_from_slice(&out);
                            }
                            out
                        }
                        AmbilightMode::Rainbow => {
                            let t = anim_epoch.elapsed().as_secs_f32() * 2.5;
                            let mut rainbow = vec![Rgb::BLACK; cfg.led_count];
                            for (i, c) in rainbow.iter_mut().enumerate() {
                                let phase = t + (i as f32 * 0.10);
                                let r = ((phase.sin() * 0.5 + 0.5) * 255.0) as u8;
                                let g = (((phase + 2.09).sin() * 0.5 + 0.5) * 255.0) as u8;
                                let b = (((phase + 4.18).sin() * 0.5 + 0.5) * 255.0) as u8;
                                *c = Rgb::new(r, g, b);
                            }
                            if let Ok(mut s) = state.write() {
                                for (col, g_px) in s.desk_glow_colors.iter_mut().enumerate() {
                                    let phase = t + (col as f32 * 0.35);
                                    *g_px = Rgb::new(
                                        ((phase.sin() * 0.5 + 0.5) * 255.0) as u8,
                                        (((phase + 2.09).sin() * 0.5 + 0.5) * 255.0) as u8,
                                        (((phase + 4.18).sin() * 0.5 + 0.5) * 255.0) as u8,
                                    );
                                }
                                s.led_colors.copy_from_slice(&rainbow);
                            }
                            rainbow
                        }
                        AmbilightMode::Win11LampArray => {
                            let (lamps, autonomous) = lighting_state
                                .read()
                                .map(|g| (g.win11_lamps, g.win11_autonomous))
                                .unwrap_or(([Rgb::BLACK; 83], true));
                            let has_active_lamps =
                                !autonomous && lamps.iter().any(|c| *c != Rgb::BLACK);
                            if has_active_lamps {
                                let mut mapped = vec![Rgb::BLACK; cfg.led_count];
                                let n = cfg.led_count.max(1);
                                for (i, c) in mapped.iter_mut().enumerate() {
                                    let lamp_idx = (i * 82) / n;
                                    *c = lamps[lamp_idx.min(81)];
                                }
                                if let Ok(mut s) = state.write() {
                                    for (col, g_px) in s.desk_glow_colors.iter_mut().enumerate() {
                                        *g_px = lamps[64 + (col % 16)];
                                    }
                                    s.led_colors.copy_from_slice(&mapped);
                                }
                                mapped
                            } else {
                                vec![accent_cache; cfg.led_count]
                            }
                        }
                        AmbilightMode::WinAccent => {
                            let out = vec![accent_cache; cfg.led_count];
                            if let Ok(mut s) = state.write() {
                                s.desk_glow_colors.fill(accent_cache);
                                s.led_colors.copy_from_slice(&out);
                            }
                            out
                        }
                        AmbilightMode::AudioRhythm => {
                            if audio_vis.is_none() {
                                audio_vis =
                                    crate::lighting_bridge::WasapiAudioVisualizer::try_new();
                            }
                            let t = anim_epoch.elapsed().as_secs_f32();
                            let bands = audio_vis
                                .as_mut()
                                .map(|v| v.sample_bands(t))
                                .unwrap_or([0.15; 16]);
                            let mut out = vec![Rgb::BLACK; cfg.led_count];
                            let n = cfg.led_count.max(1);
                            for (i, c) in out.iter_mut().enumerate() {
                                let band = bands[(i * 16) / n];
                                let hue = (i as f32 / n as f32) * std::f32::consts::TAU + t * 0.9;
                                *c = Rgb::new(
                                    (((hue.sin() * 0.5 + 0.5) * 255.0) * band) as u8,
                                    ((((hue + 2.09).sin() * 0.5 + 0.5) * 255.0) * band) as u8,
                                    ((((hue + 4.18).sin() * 0.5 + 0.5) * 255.0) * band) as u8,
                                );
                            }
                            if let Ok(mut s) = state.write() {
                                for (col, g_px) in s.desk_glow_colors.iter_mut().enumerate() {
                                    let band = bands[col];
                                    let hue = (col as f32 / 16.0) * std::f32::consts::TAU + t * 0.9;
                                    *g_px = Rgb::new(
                                        (((hue.sin() * 0.5 + 0.5) * 255.0) * band) as u8,
                                        ((((hue + 2.09).sin() * 0.5 + 0.5) * 255.0) * band) as u8,
                                        ((((hue + 4.18).sin() * 0.5 + 0.5) * 255.0) * band) as u8,
                                    );
                                }
                                s.led_colors.copy_from_slice(&out);
                            }
                            out
                        }
                        AmbilightMode::HwFire
                        | AmbilightMode::HwOcean
                        | AmbilightMode::HwConfetti => {
                            vec![Rgb::BLACK; cfg.led_count]
                        }
                    };

                    // Philips-style 3-tap spatial halo smoothing + 1.30x vivid saturation boost in ScreenMirror mode
                    let spatial_targets = if mode == AmbilightMode::ScreenMirror
                        && target_colors.len() >= 3
                    {
                        let n = target_colors.len();
                        (0..n)
                            .map(|i| {
                                let prev = target_colors[i.saturating_sub(1)];
                                let cur = target_colors[i];
                                let next = target_colors[(i + 1).min(n - 1)];
                                let r_avg = (f32::from(prev.r) * 18.0
                                    + f32::from(cur.r) * 64.0
                                    + f32::from(next.r) * 18.0)
                                    / 100.0;
                                let g_avg = (f32::from(prev.g) * 18.0
                                    + f32::from(cur.g) * 64.0
                                    + f32::from(next.g) * 18.0)
                                    / 100.0;
                                let b_avg = (f32::from(prev.b) * 18.0
                                    + f32::from(cur.b) * 64.0
                                    + f32::from(next.b) * 18.0)
                                    / 100.0;
                                let luma = 0.299 * r_avg + 0.587 * g_avg + 0.114 * b_avg;
                                let sat = 1.30_f32;
                                Rgb::new(
                                    (luma + (r_avg - luma) * sat).clamp(0.0, 255.0).round() as u8,
                                    (luma + (g_avg - luma) * sat).clamp(0.0, 255.0).round() as u8,
                                    (luma + (b_avg - luma) * sat).clamp(0.0, 255.0).round() as u8,
                                )
                            })
                            .collect::<Vec<_>>()
                    } else {
                        target_colors
                    };

                    // Asymmetric Philips temporal smoothing: snappy attack on scene cuts, silky decay on fades
                    let base_alpha = (255 - smoothness).max(1) as f32 / 256.0;
                    let alpha_up = base_alpha.max(0.38);
                    let alpha_down = (base_alpha * 0.65).max(0.08);
                    for (cur, target) in smoothed_colors.iter_mut().zip(spatial_targets.iter()) {
                        if (i16::from(target.r) - i16::from(cur.r)).abs() <= 1
                            && (i16::from(target.g) - i16::from(cur.g)).abs() <= 1
                            && (i16::from(target.b) - i16::from(cur.b)).abs() <= 1
                        {
                            continue;
                        }
                        let cur_luma = u16::from(cur.r) + u16::from(cur.g) + u16::from(cur.b);
                        let tgt_luma =
                            u16::from(target.r) + u16::from(target.g) + u16::from(target.b);
                        let alpha = if tgt_luma >= cur_luma {
                            alpha_up
                        } else {
                            alpha_down
                        };
                        let r = cur.r as f32 + alpha * (target.r as f32 - cur.r as f32);
                        let g = cur.g as f32 + alpha * (target.g as f32 - cur.g as f32);
                        let b = cur.b as f32 + alpha * (target.b as f32 - cur.b as f32);
                        *cur = Rgb::new(r.round() as u8, g.round() as u8, b.round() as u8);
                    }

                    if let Some((nc, _until, top_only)) = notify_active {
                        let pulse =
                            (anim_epoch.elapsed().as_secs_f32() * std::f32::consts::TAU * 2.5)
                                .sin()
                                * 0.4
                                + 0.6;
                        let mut tx_frame = smoothed_colors.clone();
                        let start_idx = if top_only { cfg.left_count } else { 0 };
                        let end_idx = if top_only {
                            (cfg.left_count + cfg.top_count).min(tx_frame.len())
                        } else {
                            tx_frame.len()
                        };
                        for px in &mut tx_frame[start_idx..end_idx] {
                            *px = Rgb::new(
                                (f32::from(nc.r) * pulse + f32::from(px.r) * (1.0 - pulse)).round()
                                    as u8,
                                (f32::from(nc.g) * pulse + f32::from(px.g) * (1.0 - pulse)).round()
                                    as u8,
                                (f32::from(nc.b) * pulse + f32::from(px.b) * (1.0 - pulse)).round()
                                    as u8,
                            );
                        }
                        let _ = streamer.send_frame(&tx_frame, effective_bri_pct, gamma);
                    } else {
                        let _ = streamer.send_frame(&smoothed_colors, effective_bri_pct, gamma);
                    }

                    // Sync HP Victus / Omen Case RGB with Left Edge Ambilight (Gaming PC sits left of screen)
                    if power
                        && case_power
                        && case_sync
                        && cfg.left_count > 0
                        && smoothed_colors.len() >= cfg.left_count
                    {
                        let (sum_r, sum_g, sum_b) = smoothed_colors[..cfg.left_count]
                            .iter()
                            .fold((0u32, 0u32, 0u32), |(r, g, b), c| {
                                (r + c.r as u32, g + c.g as u32, b + c.b as u32)
                            });
                        let n = cfg.left_count as u32;
                        let left_avg =
                            Rgb::new((sum_r / n) as u8, (sum_g / n) as u8, (sum_b / n) as u8);
                        let delta = (left_avg.r as i16 - last_case_rgb.r as i16).abs()
                            + (left_avg.g as i16 - last_case_rgb.g as i16).abs()
                            + (left_avg.b as i16 - last_case_rgb.b as i16).abs();
                        if last_case_update.elapsed() >= Duration::from_millis(1000) && delta >= 20
                        {
                            last_case_rgb = left_avg;
                            last_case_update = Instant::now();
                            if let Ok(mut s) = state.write() {
                                s.case_color = left_avg;
                            }
                            std::thread::spawn(move || {
                                crate::windows_pc::set_case_lighting(
                                    left_avg.r, left_avg.g, left_avg.b, true,
                                );
                            });
                        }
                    } else if (!power || !case_power) && last_case_rgb != Rgb::BLACK {
                        last_case_rgb = Rgb::BLACK;
                        std::thread::spawn(|| {
                            crate::windows_pc::set_case_lighting(0, 0, 0, false);
                        });
                    }
                }

                let elapsed = start_time.elapsed();
                if elapsed < frame_duration {
                    thread::sleep(frame_duration - elapsed);
                }
            }
        })
        .expect("Failed to spawn ambilight worker");
}

/// Detect whether Windows has switched to the Secure Desktop (UAC prompt / Lock Screen).
fn is_secure_desktop_active() -> bool {
    #[cfg(windows)]
    {
        use windows::Win32::System::StationsAndDesktops::{
            CloseDesktop, DESKTOP_ACCESS_FLAGS, GetUserObjectInformationW, OpenInputDesktop,
            UOI_NAME,
        };
        unsafe {
            let Ok(hdesk) = OpenInputDesktop(
                windows::Win32::System::StationsAndDesktops::DESKTOP_CONTROL_FLAGS(0),
                false,
                DESKTOP_ACCESS_FLAGS(0x0001), // DESKTOP_READOBJECTS
            ) else {
                // Access denied to input desktop typically means Winlogon / UAC Secure Desktop is active
                return true;
            };
            let mut buf = [0u16; 64];
            let mut needed = 0u32;
            let ok = GetUserObjectInformationW(
                windows::Win32::Foundation::HANDLE(hdesk.0),
                UOI_NAME,
                Some(buf.as_mut_ptr() as *mut core::ffi::c_void),
                (buf.len() * 2) as u32,
                Some(&mut needed),
            )
            .is_ok();
            let _ = CloseDesktop(hdesk);
            if !ok {
                return false;
            }
            let len = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
            let name = String::from_utf16_lossy(&buf[..len]);
            !name.eq_ignore_ascii_case("Default")
        }
    }
    #[cfg(not(windows))]
    {
        false
    }
}

fn post_process_sampled_leds(
    raw: &[Rgb],
    reverse_order: bool,
    over_brighten: u8,
    luminosity_threshold: u8,
) -> Vec<Rgb> {
    let mut processed = raw.to_vec();
    if luminosity_threshold > 0 || over_brighten > 0 {
        let boost = 100u16 + u16::from(over_brighten.min(100));
        for c in &mut processed {
            if c.r.max(c.g).max(c.b) <= luminosity_threshold {
                *c = Rgb::BLACK;
            } else if over_brighten > 0 {
                c.r = ((u16::from(c.r) * boost) / 100).min(255) as u8;
                c.g = ((u16::from(c.g) * boost) / 100).min(255) as u8;
                c.b = ((u16::from(c.b) * boost) / 100).min(255) as u8;
            }
        }
    }
    if reverse_order {
        processed.reverse();
    }
    processed
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_prismatik_black_bar_removal_and_color_accuracy() {
        let w = 160usize;
        let h = 100usize;
        let pitch = w * 4;
        let mut buf = vec![0u8; h * pitch];

        // Fill active 21:9 center region (y = 20..80, x = 15..145) with pure bright Red (B=0, G=0, R=240)
        // Leave top/bottom letterbox (0..20, 80..100) and left/right pillarbox (0..15, 145..160) black
        for y in 20..80 {
            for x in 15..145 {
                let off = y * pitch + x * 4;
                buf[off] = 0; // B
                buf[off + 1] = 0; // G
                buf[off + 2] = 240; // R
                buf[off + 3] = 255; // A
            }
        }
        // Put a single stray white pixel inside the top black bar (must be ignored by >=2 probe filter)
        let stray = 4 * pitch + (w / 2) * 4;
        buf[stray] = 255;
        buf[stray + 1] = 255;
        buf[stray + 2] = 255;

        let vp = unsafe { detect_active_viewport(buf.as_ptr(), pitch, w, h) };
        assert!((18..=22).contains(&vp.top), "unexpected top={}", vp.top);
        assert!(
            (78..=82).contains(&vp.bottom),
            "unexpected bottom={}",
            vp.bottom
        );
        assert!((13..=17).contains(&vp.left), "unexpected left={}", vp.left);
        assert!(
            (143..=147).contains(&vp.right),
            "unexpected right={}",
            vp.right
        );

        let mut leds = vec![Rgb::BLACK; 76];
        let mut desk = [Rgb::BLACK; 16];
        unsafe {
            sample_display_edges_and_desk_glow(
                buf.as_ptr(),
                pitch,
                w,
                h,
                20,
                36,
                20,
                &mut leds,
                &mut desk,
            );
        }

        // Top center LED and desk glow must see pure Red (240, 0, 0), NOT black bar or swapped green!
        assert_eq!(leds[38], Rgb::new(240, 0, 0));
        assert_eq!(desk[8], Rgb::new(240, 0, 0));
    }

    #[test]
    fn test_black_screen_with_center_spinner_stays_black() {
        let w = 160usize;
        let h = 100usize;
        let pitch = w * 4;
        let mut buf = vec![0u8; h * pitch];

        // Simulate Windows Restart / Boot screen: 98% pure black with a bright white
        // loading spinner + text in the center (x = 64..96, y = 38..62).
        for y in 38..62 {
            for x in 64..96 {
                let off = y * pitch + x * 4;
                buf[off] = 255;
                buf[off + 1] = 255;
                buf[off + 2] = 255;
                buf[off + 3] = 255;
            }
        }

        let vp = unsafe { detect_active_viewport(buf.as_ptr(), pitch, w, h) };
        assert_eq!(vp.left, 0);
        assert_eq!(vp.top, 0);
        assert_eq!(vp.right, w);
        assert_eq!(vp.bottom, h);

        let mut leds = vec![Rgb::BLACK; 76];
        let mut desk = [Rgb::BLACK; 16];
        unsafe {
            sample_display_edges_and_desk_glow(
                buf.as_ptr(),
                pitch,
                w,
                h,
                20,
                36,
                20,
                &mut leds,
                &mut desk,
            );
        }
        assert!(leds.iter().all(|&c| c == Rgb::BLACK));
        assert!(desk.iter().all(|&c| c == Rgb::BLACK));
    }

    #[test]
    fn test_idle_timeout_never_compounds_over_brighten_or_flips() {
        let raw = vec![
            Rgb::new(100, 40, 10),
            Rgb::new(1, 1, 1),
            Rgb::new(10, 80, 120),
        ];
        let expected_first = post_process_sampled_leds(&raw, true, 17, 2);
        // Must be reversed: index 0 becomes last element boosted by 1.17x, index 1 becomes BLACK
        assert_eq!(expected_first[0], Rgb::new(11, 93, 140));
        assert_eq!(expected_first[1], Rgb::BLACK);
        assert_eq!(expected_first[2], Rgb::new(117, 46, 11));

        // Running 200 simulated idle frames must keep raw intact and yield identical output
        for _ in 0..200 {
            let out = post_process_sampled_leds(&raw, true, 17, 2);
            assert_eq!(out, expected_first);
        }
    }
}
