//! Per-key RGB, Side Lightbar, Static/Animated User Layers, and 60 Hz Zero-Flash-Wear RAM Streaming (`Opcode 0x0F`).

use serde::{Deserialize, Serialize};

use crate::layout_tk75_iso::RGB_STREAM_SLOTS;
use crate::transport::{ChecksumKind, ProtocolError, Result};

pub const CMD_SET_LEDPARAM: u8 = 0x07;
pub const CMD_GET_LEDPARAM: u8 = 0x87;
pub const CMD_SET_SLEDPARAM: u8 = 0x08;
pub const CMD_GET_SLEDPARAM: u8 = 0x88;
pub const CMD_SET_USERPIC: u8 = 0x0C;
pub const CMD_GET_USERPIC: u8 = 0x8C;
pub const CMD_SEND_SYNC_COLOR: u8 = 0x0F;
pub const CMD_SET_USERGIF: u8 = 0x12;
pub const CMD_GET_LEDONOFF: u8 = 0x85;

const MAX_SPEED: u8 = 4;
const FLAG_DAZZLE: u8 = 8;
const FLAG_NORMAL: u8 = 7;

/// RGB888 color value.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
pub struct Rgb {
    pub r: u8,
    pub g: u8,
    pub b: u8,
}

impl Rgb {
    pub const BLACK: Self = Self { r: 0, g: 0, b: 0 };
    pub const WHITE: Self = Self {
        r: 255,
        g: 255,
        b: 255,
    };

    pub const fn new(r: u8, g: u8, b: u8) -> Self {
        Self { r, g, b }
    }

    pub fn from_u24(val: u32) -> Self {
        Self {
            r: ((val >> 16) & 0xFF) as u8,
            g: ((val >> 8) & 0xFF) as u8,
            b: (val & 0xFF) as u8,
        }
    }

    pub const fn to_u24(self) -> u32 {
        ((self.r as u32) << 16) | ((self.g as u32) << 8) | (self.b as u32)
    }

    /// Parse `#RRGGBB` or `RRGGBB` hex string.
    pub fn from_hex(s: &str) -> Result<Self> {
        let trimmed = s.trim().trim_start_matches('#').trim_start_matches("0x");
        if trimmed.len() != 6 {
            return Err(ProtocolError::InvalidParameter(format!(
                "Expected 6-digit hex RGB color, got '{s}'"
            )));
        }
        let val = u32::from_str_radix(trimmed, 16)
            .map_err(|e| ProtocolError::InvalidParameter(format!("Invalid hex RGB '{s}': {e}")))?;
        Ok(Self::from_u24(val))
    }

    pub fn to_hex(self) -> String {
        format!("#{:02X}{:02X}{:02X}", self.r, self.g, self.b)
    }

    /// Apply brightness scaling (`0..=255`).
    pub fn scale(self, alpha: u8) -> Self {
        let a = u16::from(alpha);
        Self {
            r: ((u16::from(self.r) * a) / 255) as u8,
            g: ((u16::from(self.g) * a) / 255) as u8,
            b: ((u16::from(self.b) * a) / 255) as u8,
        }
    }
}

/// All 26 hardware per-key lighting modes from `LightList` in `29ac6b74.js`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[repr(u8)]
pub enum MainLightEffect {
    Off = 0,
    AlwaysOn = 1,
    Breath = 2,
    Neon = 3,
    Wave = 4,
    Ripple = 5,
    Raindrop = 6,
    Snake = 7,
    PressAction = 8,
    Converge = 9,
    SineWave = 10,
    Kaleidoscope = 11,
    LineWave = 12,
    UserPicture = 13,
    Laser = 14,
    CircleWave = 15,
    Dazzling = 16,
    RainDown = 17,
    Meteor = 18,
    PressActionOff = 19,
    MusicFollow3 = 20,
    /// Required active mode for `Opcode 0x0F` real-time PC/LampArray/Ambilight RGB streaming!
    ScreenColor = 21,
    MusicFollow2 = 22,
    Train = 23,
    Fireworks = 24,
    UserColor = 25,
}

impl MainLightEffect {
    pub fn from_id(id: u8) -> Option<Self> {
        match id {
            0 => Some(Self::Off),
            1 => Some(Self::AlwaysOn),
            2 => Some(Self::Breath),
            3 => Some(Self::Neon),
            4 => Some(Self::Wave),
            5 => Some(Self::Ripple),
            6 => Some(Self::Raindrop),
            7 => Some(Self::Snake),
            8 => Some(Self::PressAction),
            9 => Some(Self::Converge),
            10 => Some(Self::SineWave),
            11 => Some(Self::Kaleidoscope),
            12 => Some(Self::LineWave),
            13 => Some(Self::UserPicture),
            14 => Some(Self::Laser),
            15 => Some(Self::CircleWave),
            16 => Some(Self::Dazzling),
            17 => Some(Self::RainDown),
            18 => Some(Self::Meteor),
            19 => Some(Self::PressActionOff),
            20 => Some(Self::MusicFollow3),
            21 => Some(Self::ScreenColor),
            22 => Some(Self::MusicFollow2),
            23 => Some(Self::Train),
            24 => Some(Self::Fireworks),
            25 => Some(Self::UserColor),
            _ => None,
        }
    }

    pub fn from_name(name: &str) -> Option<Self> {
        let n = name.trim().to_ascii_lowercase().replace(['-', ' '], "_");
        match n.as_str() {
            "off" | "lightoff" => Some(Self::Off),
            "on" | "solid" | "always_on" | "lightalwayson" => Some(Self::AlwaysOn),
            "breath" | "breathing" | "lightbreath" => Some(Self::Breath),
            "neon" | "lightneon" => Some(Self::Neon),
            "wave" | "lightwave" => Some(Self::Wave),
            "ripple" | "lightripple" => Some(Self::Ripple),
            "raindrop" | "lightraindrop" => Some(Self::Raindrop),
            "snake" | "lightsnake" => Some(Self::Snake),
            "press" | "press_action" | "reactive" => Some(Self::PressAction),
            "converge" | "lightconverage" => Some(Self::Converge),
            "sine" | "sine_wave" => Some(Self::SineWave),
            "kaleidoscope" => Some(Self::Kaleidoscope),
            "line_wave" => Some(Self::LineWave),
            "user_picture" | "custom" => Some(Self::UserPicture),
            "laser" => Some(Self::Laser),
            "circle_wave" => Some(Self::CircleWave),
            "dazzling" | "rainbow" => Some(Self::Dazzling),
            "rain_down" | "rain" => Some(Self::RainDown),
            "meteor" => Some(Self::Meteor),
            "press_action_off" => Some(Self::PressActionOff),
            "music" | "music_follow3" => Some(Self::MusicFollow3),
            "screen" | "screen_color" | "sync" => Some(Self::ScreenColor),
            "music_follow2" => Some(Self::MusicFollow2),
            "train" => Some(Self::Train),
            "fireworks" => Some(Self::Fireworks),
            "user_color" => Some(Self::UserColor),
            _ => None,
        }
    }

    pub const fn all() -> &'static [Self] {
        &[
            Self::Off,
            Self::AlwaysOn,
            Self::Breath,
            Self::Neon,
            Self::Wave,
            Self::Ripple,
            Self::Raindrop,
            Self::Snake,
            Self::PressAction,
            Self::Converge,
            Self::SineWave,
            Self::Kaleidoscope,
            Self::LineWave,
            Self::UserPicture,
            Self::Laser,
            Self::CircleWave,
            Self::Dazzling,
            Self::RainDown,
            Self::Meteor,
            Self::PressActionOff,
            Self::MusicFollow3,
            Self::ScreenColor,
            Self::MusicFollow2,
            Self::Train,
            Self::Fireworks,
            Self::UserColor,
        ]
    }
}

/// Side lightbar effects (`0x08` / `0x88`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[repr(u8)]
pub enum SideLightEffect {
    Off = 0,
    AlwaysOn = 1,
    Breath = 2,
    Neon = 3,
    Wave = 4,
    Snake = 5,
    MusicFollow2 = 6,
}

impl SideLightEffect {
    pub fn from_id(id: u8) -> Option<Self> {
        match id {
            0 => Some(Self::Off),
            1 => Some(Self::AlwaysOn),
            2 => Some(Self::Breath),
            3 => Some(Self::Neon),
            4 => Some(Self::Wave),
            5 => Some(Self::Snake),
            6 => Some(Self::MusicFollow2),
            _ => None,
        }
    }

    pub fn from_name(name: &str) -> Option<Self> {
        let n = name.trim().to_ascii_lowercase().replace(['-', ' '], "_");
        match n.as_str() {
            "off" => Some(Self::Off),
            "on" | "solid" | "always_on" => Some(Self::AlwaysOn),
            "breath" | "breathing" => Some(Self::Breath),
            "neon" => Some(Self::Neon),
            "wave" => Some(Self::Wave),
            "snake" => Some(Self::Snake),
            "music" | "music_follow2" => Some(Self::MusicFollow2),
            _ => None,
        }
    }
}

/// Main matrix lighting configuration (`0x07` / `0x87`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct LightSetting {
    pub effect: MainLightEffect,
    /// Animation speed (`0..=4`).
    pub speed: u8,
    /// Hardware brightness step (`0..=4`).
    pub brightness: u8,
    /// Sub-option / direction / user-pic slot (`0..=7`).
    pub option: u8,
    /// Rainbow/dazzle multicolor toggle.
    pub dazzle: bool,
    /// Static RGB color.
    pub color: Rgb,
}

impl Default for LightSetting {
    fn default() -> Self {
        Self {
            effect: MainLightEffect::AlwaysOn,
            speed: 2,
            brightness: 4,
            option: 0,
            dazzle: false,
            color: Rgb::new(0, 180, 255),
        }
    }
}

/// Side lightbar configuration (`0x08` / `0x88`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct SideLightSetting {
    pub effect: SideLightEffect,
    /// Animation speed (`0..=4`).
    pub speed: u8,
    /// Brightness (`0..=4`).
    pub brightness: u8,
    pub option: u8,
    pub dazzle: bool,
    pub color: Rgb,
}

impl Default for SideLightSetting {
    fn default() -> Self {
        Self {
            effect: SideLightEffect::Wave,
            speed: 2,
            brightness: 4,
            option: 0,
            dazzle: true,
            color: Rgb::new(0, 180, 255),
        }
    }
}

fn common_preset_color(low_nibble: u8) -> Option<Rgb> {
    match low_nibble {
        0 => Some(Rgb::from_u24(0xFF0000)),
        1 => Some(Rgb::from_u24(0xFF8000)),
        2 => Some(Rgb::from_u24(0xFFFF00)),
        3 => Some(Rgb::from_u24(0x00FF00)),
        4 => Some(Rgb::from_u24(0x00FFFF)),
        5 => Some(Rgb::from_u24(0x0000FF)),
        6 => Some(Rgb::from_u24(0xFF00FF)),
        _ => None,
    }
}

/// Encode `SET_LEDPARAM` (`0x07`) packet — MUST be sent with [`ChecksumKind::Bit8`].
pub fn encode_set_light_setting(cfg: &LightSetting) -> ([u8; 64], ChecksumKind) {
    let mut pkt = [0u8; 64];
    pkt[0] = CMD_SET_LEDPARAM;
    pkt[1] = cfg.effect as u8;
    pkt[2] = MAX_SPEED.saturating_sub(cfg.speed.min(MAX_SPEED));
    pkt[3] = cfg.brightness.min(4);

    let base_flag = if cfg.dazzle { FLAG_DAZZLE } else { FLAG_NORMAL };
    let music_flag = if cfg.dazzle { 0 } else { 4 };
    let mut flags = ((cfg.option & 0x0F) << 4) | base_flag;
    match cfg.effect {
        MainLightEffect::UserPicture => flags = (cfg.option & 0x0F) << 4,
        MainLightEffect::MusicFollow2 | MainLightEffect::MusicFollow3 => {
            flags = ((cfg.option & 0x0F) << 4) | music_flag;
        }
        MainLightEffect::ScreenColor => flags = 0,
        _ => {}
    }
    pkt[4] = flags;

    // Firmware white-balance clamp from 29ac6b74.js: 0xFFFFFF -> 16449530 (0xFAFFFA)
    let mut u24 = cfg.color.to_u24();
    if u24 == 0xFFFFFF {
        u24 = 16_449_530;
    }
    let c = Rgb::from_u24(u24);
    if cfg.effect == MainLightEffect::UserPicture {
        pkt[5] = 0;
        pkt[6] = 200;
        pkt[7] = 200;
    } else {
        pkt[5] = c.r;
        pkt[6] = c.g;
        pkt[7] = c.b;
    }
    (pkt, ChecksumKind::Bit8)
}

/// Decode `GET_LEDPARAM` (`0x87`) reply.
pub fn decode_get_light_setting(reply: &[u8; 64]) -> Result<LightSetting> {
    if reply[0] != CMD_GET_LEDPARAM {
        return Err(ProtocolError::OpcodeMismatch {
            expected: CMD_GET_LEDPARAM,
            actual: reply[0],
        });
    }
    let effect = MainLightEffect::from_id(reply[1]).unwrap_or(MainLightEffect::AlwaysOn);
    let speed = MAX_SPEED.saturating_sub(reply[2].min(MAX_SPEED));
    let brightness = reply[3];
    let option = reply[4] >> 4;
    let low = reply[4] & 0x0F;

    let mut u24 = Rgb::new(reply[5], reply[6], reply[7]).to_u24();
    if u24 == 16_449_530 {
        u24 = 0xFFFFFF;
    }
    let mut color = Rgb::from_u24(u24);
    if low != FLAG_DAZZLE
        && low != FLAG_NORMAL
        && let Some(preset) = common_preset_color(low)
    {
        color = preset;
    }
    let dazzle = match effect {
        MainLightEffect::MusicFollow2 | MainLightEffect::MusicFollow3 => low == 0,
        _ => low == FLAG_DAZZLE,
    };

    Ok(LightSetting {
        effect,
        speed,
        brightness,
        option,
        dazzle,
        color,
    })
}

/// Encode `SET_SLEDPARAM` (`0x08`) packet — MUST be sent with [`ChecksumKind::Bit8`].
pub fn encode_set_side_light_setting(cfg: &SideLightSetting) -> ([u8; 64], ChecksumKind) {
    let mut pkt = [0u8; 64];
    pkt[0] = CMD_SET_SLEDPARAM;
    pkt[1] = cfg.effect as u8;
    pkt[2] = MAX_SPEED.saturating_sub(cfg.speed.min(MAX_SPEED));
    pkt[3] = cfg.brightness.min(4);

    let base_flag = if cfg.dazzle { FLAG_DAZZLE } else { FLAG_NORMAL };
    let music_flag = if cfg.dazzle { 0 } else { 4 };
    let flags = match cfg.effect {
        SideLightEffect::Neon => FLAG_DAZZLE,
        SideLightEffect::MusicFollow2 => ((cfg.option & 0x0F) << 4) | music_flag,
        _ => ((cfg.option & 0x0F) << 4) | base_flag,
    };
    pkt[4] = flags;

    let mut u24 = cfg.color.to_u24();
    if u24 == 0xFFFFFF {
        u24 = 16_449_530;
    }
    let c = Rgb::from_u24(u24);
    pkt[5] = c.r;
    pkt[6] = c.g;
    pkt[7] = c.b;
    (pkt, ChecksumKind::Bit8)
}

/// Decode `GET_SLEDPARAM` (`0x88`) reply.
pub fn decode_get_side_light_setting(reply: &[u8; 64]) -> Result<SideLightSetting> {
    if reply[0] != CMD_GET_SLEDPARAM {
        return Err(ProtocolError::OpcodeMismatch {
            expected: CMD_GET_SLEDPARAM,
            actual: reply[0],
        });
    }
    let effect = SideLightEffect::from_id(reply[1]).unwrap_or(SideLightEffect::AlwaysOn);
    let speed = MAX_SPEED.saturating_sub(reply[2].min(MAX_SPEED));
    let brightness = reply[3];
    let option = reply[4] >> 4;
    let low = reply[4] & 0x0F;

    let mut u24 = Rgb::new(reply[5], reply[6], reply[7]).to_u24();
    if u24 == 16_449_530 {
        u24 = 0xFFFFFF;
    }
    let mut color = Rgb::from_u24(u24);
    if low != FLAG_DAZZLE
        && low != FLAG_NORMAL
        && let Some(preset) = common_preset_color(low)
    {
        color = preset;
    }
    let dazzle = if effect == SideLightEffect::MusicFollow2 {
        low == 0
    } else {
        low == FLAG_DAZZLE
    };

    Ok(SideLightSetting {
        effect,
        speed,
        brightness,
        option,
        dazzle,
        color,
    })
}

/// Encode `Opcode 0x0F` (`sendSyncColor`) real-time RAM RGB frame into 7 × 64-byte packets.
///
/// Streams 126 RGB slots (`378 bytes` + `14` zero pad bytes across 7 × 56-byte chunks) directly
/// into MCU SRAM with **zero Flash writes**.
/// Requires the keyboard to be in [`MainLightEffect::ScreenColor`] (`mode 21`).
pub fn encode_sync_color_packets(slots: &[Rgb; RGB_STREAM_SLOTS]) -> [[u8; 64]; 7] {
    let mut flat = [0u8; 7 * 56]; // 392 bytes
    for (idx, rgb) in slots.iter().enumerate() {
        let base = idx * 3;
        flat[base] = rgb.r;
        flat[base + 1] = rgb.g;
        flat[base + 2] = rgb.b;
    }

    let mut pkts = [[0u8; 64]; 7];
    for (page, pkt) in pkts.iter_mut().enumerate() {
        pkt[0] = CMD_SEND_SYNC_COLOR;
        pkt[1] = 1;
        pkt[2] = page as u8;
        pkt[3] = 56;
        pkt[4] = u8::from(page == 6);
        let start = page * 56;
        pkt[8..64].copy_from_slice(&flat[start..start + 56]);
    }
    pkts
}

/// Encode static per-key lighting layer `0..=4` (`Opcode 0x0C` `SET_USERPIC`) into 7 × 64-byte packets.
pub fn encode_user_pic_packets(layer: u8, slots: &[Rgb; RGB_STREAM_SLOTS]) -> [[u8; 64]; 7] {
    let mut flat = [0u8; 7 * 56];
    for (idx, rgb) in slots.iter().enumerate() {
        let base = idx * 3;
        flat[base] = rgb.r;
        flat[base + 1] = rgb.g;
        flat[base + 2] = rgb.b;
    }

    let mut pkts = [[0u8; 64]; 7];
    for (page, pkt) in pkts.iter_mut().enumerate() {
        pkt[0] = CMD_SET_USERPIC;
        pkt[1] = layer.min(4);
        pkt[2] = 0xFF;
        pkt[3] = page as u8;
        pkt[4] = if page == 6 { (378 - 56 * 6) as u8 } else { 56 };
        pkt[5] = u8::from(page == 6);
        let start = page * 56;
        pkt[8..64].copy_from_slice(&flat[start..start + 56]);
    }
    pkts
}

/// Encode a single animated per-key GIF frame (`Opcode 0x12` `SET_USERGIF`) into 7 × 64-byte packets.
pub fn encode_user_gif_frame(
    current_frame: u8,
    total_frames: u8,
    frame_delay_ms: u16,
    slots: &[Rgb; RGB_STREAM_SLOTS],
) -> [[u8; 64]; 7] {
    let mut flat = [0u8; 7 * 56];
    for (idx, rgb) in slots.iter().enumerate() {
        let base = idx * 3;
        flat[base] = rgb.r;
        flat[base + 1] = rgb.g;
        flat[base + 2] = rgb.b;
    }

    let mut pkts = [[0u8; 64]; 7];
    for (page, pkt) in pkts.iter_mut().enumerate() {
        pkt[0] = CMD_SET_USERGIF;
        pkt[1] = current_frame;
        pkt[2] = page as u8;
        pkt[3] = 1;
        pkt[4] = total_frames;
        pkt[5] = (frame_delay_ms & 0xFF) as u8;
        pkt[6] = ((frame_delay_ms >> 8) & 0xFF) as u8;
        let start = page * 56;
        pkt[8..64].copy_from_slice(&flat[start..start + 56]);
    }
    pkts
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_sync_color_packet_framing() {
        let mut slots = [Rgb::BLACK; RGB_STREAM_SLOTS];
        slots[0] = Rgb::new(0x12, 0x34, 0x56); // Escape at slot 0
        slots[125] = Rgb::new(0xAA, 0xBB, 0xCC); // Last active slot
        let pkts = encode_sync_color_packets(&slots);
        assert_eq!(pkts[0][0..5], [0x0F, 1, 0, 56, 0]);
        assert_eq!(pkts[0][8..11], [0x12, 0x34, 0x56]);
        assert_eq!(pkts[6][0..5], [0x0F, 1, 6, 56, 1]); // is_last = 1 on page 6
        // Slot 125 starts at byte 375 -> page 6 offset (375 - 336) = 39 -> pkt[8 + 39] = pkt[47]
        assert_eq!(pkts[6][47..50], [0xAA, 0xBB, 0xCC]);
    }

    #[test]
    fn test_light_setting_roundtrip() {
        let orig = LightSetting {
            effect: MainLightEffect::Wave,
            speed: 3,
            brightness: 4,
            option: 1,
            dazzle: false,
            color: Rgb::WHITE,
        };
        let (set_pkt, csum) = encode_set_light_setting(&orig);
        assert_eq!(csum, ChecksumKind::Bit8);
        let mut reply = set_pkt;
        reply[0] = CMD_GET_LEDPARAM;
        let decoded = decode_get_light_setting(&reply).unwrap();
        assert_eq!(decoded, orig);
    }
}
