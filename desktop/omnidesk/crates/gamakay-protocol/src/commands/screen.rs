//! 128×128 `RGB565` TFT LCD Engine: RTC Clock Sync (`0x28`), System Telemetry (`0x22`),
//! Image/GIF Frame Encoding (`0xA5`/`0x25`), and Home Assistant Notification Card Renderer.

use std::path::Path;

use ab_glyph::{Font, FontArc, PxScale, ScaleFont};
use image::{DynamicImage, GenericImageView, Rgba, RgbaImage, imageops::FilterType};
use serde::{Deserialize, Serialize};

use crate::commands::lighting::Rgb;
use crate::transport::{ProtocolError, Result};

pub const TFT_WIDTH: u32 = 128;
pub const TFT_HEIGHT: u32 = 128;
pub const TFT_RGB565_FRAME_BYTES: usize = (TFT_WIDTH as usize) * (TFT_HEIGHT as usize) * 2; // 32,768

pub const CMD_SET_OLEDOPTION: u8 = 0x22;
pub const CMD_SET_TFTLCDDATA: u8 = 0x25;
pub const CMD_SET_OLEDLANGUAGE: u8 = 0x27;
pub const CMD_SET_OLEDCLOCK: u8 = 0x28;
pub const CMD_GET_TFTLCDDATA: u8 = 0xA5;
pub const CMD_SET_FLASHCHIPERASE: u8 = 0xAC;
pub const CMD_GET_OLED_VERSION: u8 = 0xAD;
pub const CMD_GET_MLED_VERSION: u8 = 0xAE;

/// Real-time clock timestamp pushed to the keyboard's TFT screen (`Opcode 0x28`, RAM-only).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct RtcTimestamp {
    pub year: u16,
    pub month: u8,
    pub day: u8,
    pub hour: u8,
    pub minute: u8,
    pub second: u8,
    #[serde(default = "default_date_format")]
    pub date_format: u8,
}

fn default_date_format() -> u8 {
    2 // 2 = DD.MM.YY German standard
}

impl RtcTimestamp {
    /// Read the local host date and time on Windows using `GetLocalTime`.
    #[cfg(target_os = "windows")]
    pub fn now_local() -> Self {
        unsafe {
            let st = windows::Win32::System::SystemInformation::GetLocalTime();
            Self {
                year: st.wYear,
                month: st.wMonth as u8,
                day: st.wDay as u8,
                hour: st.wHour as u8,
                minute: st.wMinute as u8,
                second: st.wSecond as u8,
                date_format: 2,
            }
        }
    }

    /// Fallback implementation for non-Windows platforms.
    #[cfg(not(target_os = "windows"))]
    pub fn now_local() -> Self {
        let secs = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap_or_default()
            .as_secs() as i64;
        let days = secs.div_euclid(86_400);
        let rem = secs.rem_euclid(86_400);
        let z = days + 719_468;
        let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
        let doe = (z - era * 146_097) as u32;
        let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
        let y = yoe as i64 + era * 400;
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        let mp = (5 * doy + 2) / 153;
        let d = doy - (153 * mp + 2) / 5 + 1;
        let m = if mp < 10 { mp + 3 } else { mp - 9 };
        let year = (if m <= 2 { y + 1 } else { y }) as u16;
        Self {
            year,
            month: m as u8,
            day: d as u8,
            hour: (rem / 3600) as u8,
            minute: ((rem % 3600) / 60) as u8,
            second: (rem % 60) as u8,
            date_format: 2,
        }
    }

    /// Format date according to configurable string pattern (`DD.MM.YY`, `DD.MM.YYYY`, `YYYY-MM-DD`, `MM/DD/YYYY`).
    pub fn format_date(&self, fmt: &str) -> String {
        match fmt {
            "DD.MM.YY" => format!("{:02}.{:02}.{:02}", self.day, self.month, self.year % 100),
            "DD.MM.YYYY" => format!("{:02}.{:02}.{:04}", self.day, self.month, self.year),
            "MM/DD/YYYY" => format!("{:02}/{:02}/{:04}", self.month, self.day, self.year),
            "YYYY-MM-DD" => format!("{:04}-{:02}-{:02}", self.year, self.month, self.day),
            _ => format!("{:02}.{:02}.{:02}", self.day, self.month, self.year % 100),
        }
    }

    pub fn encode_packet(self) -> [u8; 64] {
        let mut pkt = [0u8; 64];
        pkt[0] = CMD_SET_OLEDCLOCK;
        pkt[1] = self.date_format;
        pkt[8] = (self.year >> 8) as u8;
        pkt[9] = (self.year & 0xFF) as u8;
        pkt[10] = self.month.clamp(1, 12);
        pkt[11] = self.day.clamp(1, 31);
        pkt[12] = self.hour.min(23);
        pkt[13] = self.minute.min(59);
        pkt[14] = self.second.min(59);
        pkt
    }
}

/// Host PC / Home Assistant system telemetry displayed on the TFT (`Opcode 0x22`, RAM-only).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
pub struct ScreenSystemInfo {
    pub disk_available_gb: u16,
    pub disk_total_gb: u16,
    pub mem_used_gb: u16,
    pub mem_total_gb: u16,
    pub cpu_usage_pct: u8,
    pub cpu_temp_c: u8,
    pub net_up_gb: u16,
    pub net_down_gb: u16,
}

impl ScreenSystemInfo {
    pub fn encode_packet(self) -> [u8; 64] {
        let mut pkt = [0u8; 64];
        pkt[0] = CMD_SET_OLEDOPTION;
        pkt[8..10].copy_from_slice(&self.disk_available_gb.to_le_bytes());
        pkt[10..12].copy_from_slice(&self.disk_total_gb.to_le_bytes());
        pkt[12..14].copy_from_slice(&self.mem_used_gb.to_le_bytes());
        pkt[14..16].copy_from_slice(&self.mem_total_gb.to_le_bytes());
        pkt[16] = self.cpu_usage_pct.min(100);
        pkt[17] = self.cpu_temp_c;
        pkt[18..20].copy_from_slice(&self.net_up_gb.to_le_bytes());
        pkt[20..22].copy_from_slice(&self.net_down_gb.to_le_bytes());
        pkt
    }
}

/// Screen display orientation for custom image and card rendering on the 128×128 TFT.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
pub enum ScreenOrientation {
    /// Normal upright (0° rotation, standard RGB565 row-major order).
    #[default]
    Normal,
    Rotate90,
    Rotate180,
    Rotate270,
    /// Transpose `(x, y) -> (y, x)` (diagonal reflection).
    Transpose,
}

impl ScreenOrientation {
    pub fn from_name(s: &str) -> Self {
        match s.trim().to_ascii_lowercase().as_str() {
            "rotate90" | "90" | "cw" => Self::Rotate90,
            "rotate180" | "180" => Self::Rotate180,
            "rotate270" | "270" | "ccw" => Self::Rotate270,
            "transpose" => Self::Transpose,
            _ => Self::Normal,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Normal => "normal",
            Self::Rotate90 => "rotate90",
            Self::Rotate180 => "rotate180",
            Self::Rotate270 => "rotate270",
            Self::Transpose => "transpose",
        }
    }
}

/// Convert an `RGB888` pixel into Big-Endian 16-bit `RGB565` (`[hi, lo]`).
#[inline]
pub const fn rgb888_to_rgb565_be(r: u8, g: u8, b: u8) -> [u8; 2] {
    let r5 = ((r as u16) >> 3) & 0x1F;
    let g6 = ((g as u16) >> 2) & 0x3F;
    let b5 = ((b as u16) >> 3) & 0x1F;
    let packed = (r5 << 11) | (g6 << 5) | b5;
    packed.to_be_bytes()
}

/// Resize and center-crop any `DynamicImage` to `128×128` and encode as a `32,768`-byte Big-Endian `RGB565` buffer,
/// applying `ScreenOrientation::Normal` (standard upright) by default.
pub fn encode_image_to_rgb565(img: &DynamicImage) -> [u8; TFT_RGB565_FRAME_BYTES] {
    encode_image_to_rgb565_oriented(img, ScreenOrientation::Normal)
}

/// Resize and encode `DynamicImage` with configurable orientation.
///
/// Note: GamaKay TK75 HE V2 (`RY5088`, `dev_id = 3138`) firmware uses `"col"` scan order
/// (`x` outer loop `0..128`, `y` inner loop `0..128`, Big-Endian RGB565).
/// Therefore `Normal`, `Rotate90`, `Rotate180`, and `Rotate270` all output in `"col"` scan order
/// after applying the requested rotation, while `Transpose` outputs `"row"` scan order.
pub fn encode_image_to_rgb565_oriented(
    img: &DynamicImage,
    orientation: ScreenOrientation,
) -> [u8; TFT_RGB565_FRAME_BYTES] {
    let (w, h) = img.dimensions();
    let square = if w != h {
        let side = w.min(h);
        img.crop_imm((w - side) / 2, (h - side) / 2, side, side)
    } else {
        img.clone()
    };
    let resized = square
        .resize_exact(TFT_WIDTH, TFT_HEIGHT, FilterType::Lanczos3)
        .to_rgb8();

    let mut out = [0u8; TFT_RGB565_FRAME_BYTES];
    match orientation {
        ScreenOrientation::Normal => {
            let mut idx = 0;
            for x in 0..TFT_WIDTH {
                for y in 0..TFT_HEIGHT {
                    let px = resized.get_pixel(x, y);
                    let [hi, lo] = rgb888_to_rgb565_be(px[0], px[1], px[2]);
                    out[idx * 2] = hi;
                    out[idx * 2 + 1] = lo;
                    idx += 1;
                }
            }
        }
        ScreenOrientation::Transpose => {
            for (idx, px) in resized.pixels().enumerate() {
                let [hi, lo] = rgb888_to_rgb565_be(px[0], px[1], px[2]);
                out[idx * 2] = hi;
                out[idx * 2 + 1] = lo;
            }
        }
        ScreenOrientation::Rotate90 => {
            let rot = image::imageops::rotate90(&resized);
            let mut idx = 0;
            for x in 0..TFT_WIDTH {
                for y in 0..TFT_HEIGHT {
                    let px = rot.get_pixel(x, y);
                    let [hi, lo] = rgb888_to_rgb565_be(px[0], px[1], px[2]);
                    out[idx * 2] = hi;
                    out[idx * 2 + 1] = lo;
                    idx += 1;
                }
            }
        }
        ScreenOrientation::Rotate180 => {
            let rot = image::imageops::rotate180(&resized);
            let mut idx = 0;
            for x in 0..TFT_WIDTH {
                for y in 0..TFT_HEIGHT {
                    let px = rot.get_pixel(x, y);
                    let [hi, lo] = rgb888_to_rgb565_be(px[0], px[1], px[2]);
                    out[idx * 2] = hi;
                    out[idx * 2 + 1] = lo;
                    idx += 1;
                }
            }
        }
        ScreenOrientation::Rotate270 => {
            let rot = image::imageops::rotate270(&resized);
            let mut idx = 0;
            for x in 0..TFT_WIDTH {
                for y in 0..TFT_HEIGHT {
                    let px = rot.get_pixel(x, y);
                    let [hi, lo] = rgb888_to_rgb565_be(px[0], px[1], px[2]);
                    out[idx * 2] = hi;
                    out[idx * 2 + 1] = lo;
                    idx += 1;
                }
            }
        }
    }
    out
}

/// Encode `GET_TFTLCDDATA` (`0xA5`) upload handshake header packet.
pub fn encode_tft_upload_handshake(
    slot: u8,
    current_frame: u8,
    total_frames: u8,
    frame_delay_ticks: u8,
    payload_len: usize,
) -> [u8; 64] {
    let mut pkt = [0u8; 64];
    let len = payload_len as u32;
    let right: u16 = TFT_WIDTH as u16;
    let bottom: u16 = TFT_HEIGHT as u16;

    pkt[0] = CMD_GET_TFTLCDDATA;
    pkt[1] = current_frame;
    pkt[2] = total_frames.max(1);
    pkt[3] = frame_delay_ticks;
    pkt[4] = (len & 0xFF) as u8;
    pkt[5] = ((len >> 8) & 0xFF) as u8;
    pkt[6] = 0;
    pkt[8] = 0; // left lo
    pkt[9] = 0; // top lo
    pkt[10] = (right & 0xFF) as u8;
    pkt[11] = (bottom & 0xFF) as u8;
    pkt[12] = 0;
    pkt[13] = 0;
    pkt[14] = (right >> 8) as u8;
    pkt[15] = (bottom >> 8) as u8;
    pkt[16] = ((len >> 16) & 0xFF) as u8;
    pkt[17] = ((len >> 24) & 0xFF) as u8;
    pkt[18] = slot.min(4);
    pkt
}

/// Encode `SET_TFTLCDDATA` (`0x25`) 56-byte chunk stream packets for a single frame.
pub fn encode_tft_data_chunks(
    current_frame: u8,
    total_frames: u8,
    frame_delay_ticks: u8,
    rgb565_data: &[u8],
) -> Vec<[u8; 64]> {
    let total_chunks = rgb565_data.len().div_ceil(56);
    let mut pkts = Vec::with_capacity(total_chunks);
    for (chunk_idx, slice) in rgb565_data.chunks(56).enumerate() {
        let mut pkt = [0u8; 64];
        pkt[0] = CMD_SET_TFTLCDDATA;
        pkt[1] = current_frame;
        pkt[2] = total_frames.max(1);
        pkt[3] = frame_delay_ticks;
        pkt[4] = (chunk_idx & 0xFF) as u8;
        pkt[5] = ((chunk_idx >> 8) & 0xFF) as u8;
        pkt[6] = slice.len() as u8;
        pkt[8..8 + slice.len()].copy_from_slice(slice);
        pkts.push(pkt);
    }
    pkts
}

/// Structured Home Assistant / Desktop Notification Card rendered to `128×128` pixels.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ScreenCard {
    pub title: String,
    pub value: String,
    pub subtitle: String,
    pub footer: String,
    pub accent_color: Rgb,
    pub bg_color: Rgb,
}

impl Default for ScreenCard {
    fn default() -> Self {
        Self {
            title: String::from("HOME ASSISTANT"),
            value: String::from("OK"),
            subtitle: String::new(),
            footer: String::from("TK75 HE V2"),
            accent_color: Rgb::new(0, 190, 255),
            bg_color: Rgb::new(14, 18, 28),
        }
    }
}

impl ScreenCard {
    /// Create a high-contrast, crystal-clear 128×128 Clock Card with configurable German date format.
    pub fn clock_card(ts: &RtcTimestamp, date_format: &str) -> Self {
        let date_str = ts.format_date(date_format);
        let time_str = format!("{:02}:{:02}", ts.hour, ts.minute);
        Self {
            title: String::from("GamaKay TK75"),
            value: time_str,
            subtitle: date_str,
            footer: String::from("gaming-pc • DE"),
            accent_color: Rgb::new(0, 190, 255),
            bg_color: Rgb::new(12, 14, 20),
        }
    }

    /// Render the card into a `128×128` RGBA image (using system Segoe UI / DejaVu if present,
    /// or the built-in crisp pixel glyph engine as deterministic fallback).
    pub fn render_image(&self) -> RgbaImage {
        let mut canvas = RgbaImage::from_pixel(
            TFT_WIDTH,
            TFT_HEIGHT,
            Rgba([self.bg_color.r, self.bg_color.g, self.bg_color.b, 255]),
        );

        // Top accent banner (24 px tall)
        for y in 0..24 {
            for x in 0..TFT_WIDTH {
                canvas.put_pixel(
                    x,
                    y,
                    Rgba([
                        self.accent_color.r,
                        self.accent_color.g,
                        self.accent_color.b,
                        255,
                    ]),
                );
            }
        }
        // Subtle border & footer divider
        let border = Rgba([
            self.accent_color.r / 2,
            self.accent_color.g / 2,
            self.accent_color.b / 2,
            255,
        ]);
        for x in 0..TFT_WIDTH {
            canvas.put_pixel(x, 0, border);
            canvas.put_pixel(x, TFT_HEIGHT - 1, border);
            canvas.put_pixel(x, 106, border);
        }
        for y in 0..TFT_HEIGHT {
            canvas.put_pixel(0, y, border);
            canvas.put_pixel(TFT_WIDTH - 1, y, border);
        }

        if let Some(font) = try_load_system_font() {
            draw_ttf_text(
                &mut canvas,
                &font,
                &self.title,
                6,
                4,
                15.0,
                Rgba([10, 12, 18, 255]),
            );
            draw_ttf_text(
                &mut canvas,
                &font,
                &self.value,
                8,
                36,
                28.0,
                Rgba([255, 255, 255, 255]),
            );
            if !self.subtitle.is_empty() {
                draw_ttf_text(
                    &mut canvas,
                    &font,
                    &self.subtitle,
                    8,
                    76,
                    15.0,
                    Rgba([190, 205, 225, 255]),
                );
            }
            if !self.footer.is_empty() {
                draw_ttf_text(
                    &mut canvas,
                    &font,
                    &self.footer,
                    8,
                    110,
                    13.0,
                    Rgba([130, 150, 175, 255]),
                );
            }
        } else {
            draw_bitmap_text(&mut canvas, &self.title, 6, 8, 1, Rgba([10, 12, 18, 255]));
            draw_bitmap_text(
                &mut canvas,
                &self.value,
                8,
                44,
                2,
                Rgba([255, 255, 255, 255]),
            );
            draw_bitmap_text(
                &mut canvas,
                &self.subtitle,
                8,
                80,
                1,
                Rgba([190, 205, 225, 255]),
            );
            draw_bitmap_text(
                &mut canvas,
                &self.footer,
                8,
                112,
                1,
                Rgba([130, 150, 175, 255]),
            );
        }

        canvas
    }

    /// Render directly to a `32,768`-byte Big-Endian `RGB565` buffer ready for `Opcode 0x25` with `ScreenOrientation::Normal`.
    pub fn render_rgb565(&self) -> [u8; TFT_RGB565_FRAME_BYTES] {
        self.render_rgb565_oriented(ScreenOrientation::Normal)
    }

    /// Render directly to a `32,768`-byte Big-Endian `RGB565` buffer with configurable display orientation.
    pub fn render_rgb565_oriented(
        &self,
        orientation: ScreenOrientation,
    ) -> [u8; TFT_RGB565_FRAME_BYTES] {
        let img = DynamicImage::ImageRgba8(self.render_image());
        encode_image_to_rgb565_oriented(&img, orientation)
    }

    /// Encode the `128×128` card as an in-memory PNG matching the exact oriented pixel layout.
    pub fn render_png_bytes(&self, orientation: ScreenOrientation) -> Result<Vec<u8>> {
        let base = DynamicImage::ImageRgba8(self.render_image());
        let oriented = match orientation {
            ScreenOrientation::Rotate90 => base.rotate90(),
            ScreenOrientation::Rotate180 => base.rotate180(),
            ScreenOrientation::Rotate270 => base.rotate270(),
            _ => base,
        };
        let mut cursor = std::io::Cursor::new(Vec::new());
        oriented
            .write_to(&mut cursor, image::ImageFormat::Png)
            .map_err(|e| ProtocolError::ScreenError(e.to_string()))?;
        Ok(cursor.into_inner())
    }

    /// Save a PNG preview of the `128×128` card to disk.
    pub fn save_png_preview(&self, path: impl AsRef<Path>) -> Result<()> {
        self.render_image()
            .save(path)
            .map_err(|e| ProtocolError::ScreenError(e.to_string()))
    }
}

fn try_load_system_font() -> Option<FontArc> {
    let candidates = [
        "C:/Windows/Fonts/seguisb.ttf",
        "C:/Windows/Fonts/segoeui.ttf",
        "C:/Windows/Fonts/arial.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    ];
    for p in candidates {
        if let Ok(bytes) = std::fs::read(p)
            && let Ok(font) = FontArc::try_from_vec(bytes)
        {
            return Some(font);
        }
    }
    None
}

fn draw_ttf_text(
    canvas: &mut RgbaImage,
    font: &FontArc,
    text: &str,
    x_start: i32,
    y_start: i32,
    px: f32,
    color: Rgba<u8>,
) {
    let scaled = font.as_scaled(PxScale::from(px));
    let mut caret_x = x_start as f32;
    let baseline_y = y_start as f32 + scaled.ascent();

    for ch in text.chars() {
        let glyph_id = scaled.glyph_id(ch);
        let glyph = glyph_id
            .with_scale_and_position(PxScale::from(px), ab_glyph::point(caret_x, baseline_y));
        caret_x += scaled.h_advance(glyph_id);
        if caret_x > (TFT_WIDTH as f32 - 4.0) {
            break;
        }
        if let Some(outlined) = font.outline_glyph(glyph) {
            let bounds = outlined.px_bounds();
            outlined.draw(|gx, gy, cov| {
                if cov < 0.15 {
                    return;
                }
                let px_x = bounds.min.x as i32 + gx as i32;
                let px_y = bounds.min.y as i32 + gy as i32;
                if px_x >= 0 && px_x < TFT_WIDTH as i32 && px_y >= 0 && px_y < TFT_HEIGHT as i32 {
                    let bg = canvas.get_pixel(px_x as u32, px_y as u32);
                    let blend = |fg_c: u8, bg_c: u8| -> u8 {
                        ((fg_c as f32) * cov + (bg_c as f32) * (1.0 - cov)).round() as u8
                    };
                    canvas.put_pixel(
                        px_x as u32,
                        px_y as u32,
                        Rgba([
                            blend(color[0], bg[0]),
                            blend(color[1], bg[1]),
                            blend(color[2], bg[2]),
                            255,
                        ]),
                    );
                }
            });
        }
    }
}

fn glyph_5x7(ch: char) -> [u8; 7] {
    match ch.to_ascii_uppercase() {
        'A' => [0x0E, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11],
        'B' => [0x1E, 0x11, 0x11, 0x1E, 0x11, 0x11, 0x1E],
        'C' => [0x0E, 0x11, 0x10, 0x10, 0x10, 0x11, 0x0E],
        'D' => [0x1C, 0x12, 0x11, 0x11, 0x11, 0x12, 0x1C],
        'E' => [0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x1F],
        'F' => [0x1F, 0x10, 0x10, 0x1E, 0x10, 0x10, 0x10],
        'G' => [0x0E, 0x11, 0x10, 0x17, 0x11, 0x11, 0x0F],
        'H' => [0x11, 0x11, 0x11, 0x1F, 0x11, 0x11, 0x11],
        'I' => [0x0E, 0x04, 0x04, 0x04, 0x04, 0x04, 0x0E],
        'J' => [0x07, 0x02, 0x02, 0x02, 0x12, 0x12, 0x0C],
        'K' => [0x11, 0x12, 0x14, 0x18, 0x14, 0x12, 0x11],
        'L' => [0x10, 0x10, 0x10, 0x10, 0x10, 0x10, 0x1F],
        'M' => [0x11, 0x1B, 0x15, 0x15, 0x11, 0x11, 0x11],
        'N' => [0x11, 0x19, 0x15, 0x13, 0x11, 0x11, 0x11],
        'O' => [0x0E, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E],
        'P' => [0x1E, 0x11, 0x11, 0x1E, 0x10, 0x10, 0x10],
        'Q' => [0x0E, 0x11, 0x11, 0x11, 0x15, 0x12, 0x0D],
        'R' => [0x1E, 0x11, 0x11, 0x1E, 0x14, 0x12, 0x11],
        'S' => [0x0F, 0x10, 0x10, 0x0E, 0x01, 0x01, 0x1E],
        'T' => [0x1F, 0x04, 0x04, 0x04, 0x04, 0x04, 0x04],
        'U' => [0x11, 0x11, 0x11, 0x11, 0x11, 0x11, 0x0E],
        'V' => [0x11, 0x11, 0x11, 0x11, 0x11, 0x0A, 0x04],
        'W' => [0x11, 0x11, 0x11, 0x15, 0x15, 0x1B, 0x11],
        'X' => [0x11, 0x11, 0x0A, 0x04, 0x0A, 0x11, 0x11],
        'Y' => [0x11, 0x11, 0x0A, 0x04, 0x04, 0x04, 0x04],
        'Z' => [0x1F, 0x01, 0x02, 0x04, 0x08, 0x10, 0x1F],
        '0' => [0x0E, 0x11, 0x13, 0x15, 0x19, 0x11, 0x0E],
        '1' => [0x04, 0x0C, 0x04, 0x04, 0x04, 0x04, 0x0E],
        '2' => [0x0E, 0x11, 0x01, 0x02, 0x04, 0x08, 0x1F],
        '3' => [0x1F, 0x02, 0x04, 0x02, 0x01, 0x11, 0x0E],
        '4' => [0x02, 0x06, 0x0A, 0x12, 0x1F, 0x02, 0x02],
        '5' => [0x1F, 0x10, 0x1E, 0x01, 0x01, 0x11, 0x0E],
        '6' => [0x06, 0x08, 0x10, 0x1E, 0x11, 0x11, 0x0E],
        '7' => [0x1F, 0x01, 0x02, 0x04, 0x08, 0x08, 0x08],
        '8' => [0x0E, 0x11, 0x11, 0x0E, 0x11, 0x11, 0x0E],
        '9' => [0x0E, 0x11, 0x11, 0x0F, 0x01, 0x02, 0x0C],
        ':' => [0x00, 0x04, 0x04, 0x00, 0x04, 0x04, 0x00],
        '.' => [0x00, 0x00, 0x00, 0x00, 0x00, 0x0C, 0x0C],
        '-' => [0x00, 0x00, 0x00, 0x1F, 0x00, 0x00, 0x00],
        '%' => [0x18, 0x19, 0x02, 0x04, 0x08, 0x13, 0x03],
        '/' => [0x01, 0x02, 0x02, 0x04, 0x08, 0x08, 0x10],
        '!' => [0x04, 0x04, 0x04, 0x04, 0x04, 0x00, 0x04],
        ' ' => [0; 7],
        _ => [0x0E, 0x11, 0x02, 0x04, 0x04, 0x00, 0x04],
    }
}

fn draw_bitmap_text(
    canvas: &mut RgbaImage,
    text: &str,
    x_start: u32,
    y_start: u32,
    scale: u32,
    color: Rgba<u8>,
) {
    let mut cx = x_start;
    for ch in text.chars() {
        let rows = glyph_5x7(ch);
        for (ry, &mask) in rows.iter().enumerate() {
            for rx in 0..5u32 {
                if (mask & (1 << (4 - rx))) != 0 {
                    for sy in 0..scale {
                        for sx in 0..scale {
                            let px = cx + rx * scale + sx;
                            let py = y_start + (ry as u32) * scale + sy;
                            if px < TFT_WIDTH && py < TFT_HEIGHT {
                                canvas.put_pixel(px, py, color);
                            }
                        }
                    }
                }
            }
        }
        cx += 6 * scale;
        if cx + 5 * scale >= TFT_WIDTH {
            break;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_rgb565_big_endian_conversion() {
        assert_eq!(rgb888_to_rgb565_be(255, 0, 0), [0xF8, 0x00]);
        assert_eq!(rgb888_to_rgb565_be(0, 255, 0), [0x07, 0xE0]);
        assert_eq!(rgb888_to_rgb565_be(0, 0, 255), [0x00, 0x1F]);
        assert_eq!(rgb888_to_rgb565_be(255, 255, 255), [0xFF, 0xFF]);
    }

    #[test]
    fn test_screen_card_renders_exact_32768_bytes() {
        let card = ScreenCard {
            title: "SOLAR POWER".into(),
            value: "4.2 kW".into(),
            subtitle: "Battery: 88%".into(),
            footer: "homeassistant.local".into(),
            ..ScreenCard::default()
        };
        let frame = card.render_rgb565();
        assert_eq!(frame.len(), 32_768);
        let chunks = encode_tft_data_chunks(0, 1, 10, &frame);
        assert_eq!(chunks.len(), 586); // ceil(32768 / 56) = 586
    }
}
