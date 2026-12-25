//! USB & 2.4 GHz HID Feature Report framing, checksums, and device discovery for `RY5088`.

use std::collections::VecDeque;
use std::thread;
use std::time::Duration;

use hidapi::{DeviceInfo, HidApi, HidDevice};
use serde::{Deserialize, Serialize};
use thiserror::Error;
use tracing::{debug, trace};

/// Yichip / RongYuan USB Vendor ID used by GamaKay RY5088 devices.
pub const GAMAKAY_VID: u16 = 0x3151;

/// GamaKay TK75 HE V2 / Tri-Mode 8K RY5088 USB Product ID.
pub const TK75_HE_V2_PID: u16 = 0x5030;

/// USB Bootloader Product ID (`Usage Page 0xFF01, Usage 0x0001`).
pub const BOOTLOADER_PID: u16 = 0x502A;

/// Vendor-defined HID Usage Page for configuration and events.
pub const VENDOR_USAGE_PAGE: u16 = 0xFFFF;

/// Feature-report configuration Usage (`MI_02`).
pub const CONFIG_USAGE: u16 = 0x0002;

/// Input-report asynchronous vendor event Usage (`MI_01`).
pub const EVENT_USAGE: u16 = 0x0001;

/// Known RongYuan 2.4 GHz wireless receiver `(VID, PID)` pairs from GAMAKAY Driver v4 (`YP`) & Akko 5075.
pub const DONGLE_VID_PIDS: &[(u16, u16)] = &[
    (0x3151, 0x4011), // Akko 5075 2.4G Wireless Receiver
    (0x3151, 0x5007),
    (0x3151, 0x5020),
    (0x3151, 0x5038),
    (0x3151, 0x503F),
    (0x3151, 0x5040),
    (0x3151, 0x504B),
    (0x347A, 0xA302),
    (0x374A, 0xA322),
];

/// Supported RY5088 / Akko keyboard wired `PID`s on `VID 0x3151`.
pub const KEYBOARD_PIDS: &[u16] = &[
    0x5030, // GamaKay TK75 HE V2
    0x502C, // GamaKay TK75 HE
    0x502D, // GamaKay TK75 V7
    0x502E, // GamaKay LK75
    0x502F, // GamaKay NS68
    0x5033, // GamaKay TK75 TMR
    0x5041, // GamaKay NS75
    0x4015, // Akko 5075 Wired
    0x5002, // Akko 5075B Wired
];

#[derive(Debug, Error)]
pub enum ProtocolError {
    #[error("HID API error: {0}")]
    Hid(#[from] hidapi::HidError),

    #[error("No compatible GamaKay RY5088 keyboard or 2.4 GHz receiver found")]
    DeviceNotFound,

    #[error("2.4 GHz receiver found, but keyboard is offline or asleep")]
    WirelessOffline,

    #[error("Unexpected response opcode: expected 0x{expected:02X}, got 0x{actual:02X}")]
    OpcodeMismatch { expected: u8, actual: u8 },

    #[error("Invalid parameter: {0}")]
    InvalidParameter(String),

    #[error("Image or screen encoding error: {0}")]
    ScreenError(String),

    #[error("Device refused operation or timed out: {0}")]
    DeviceRefused(String),
}

pub type Result<T> = std::result::Result<T, ProtocolError>;

/// Checksum calculation mode for 64-byte RY5088 Feature Reports.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ChecksumKind {
    /// `pkt[7] = 0xFF - (sum(pkt[0..7]) & 0xFF)` (used for almost all opcodes).
    Bit7,
    /// `pkt[8] = 0xFF - (sum(pkt[0..8]) & 0xFF)` (used ONLY for `0x07` and `0x08` LED settings).
    Bit8,
    /// Raw payload without checksum mutation (used for bootloader data chunks).
    None,
}

/// Active transport link to the keyboard.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ConnectionMode {
    Usb,
    Dongle24G,
    BluetoothLe,
    Mock,
}

/// Summary of a discovered HID interface for diagnostics and multi-keyboard detection.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HidInterfaceSummary {
    pub vid: u16,
    pub pid: u16,
    pub release_number: u16,
    pub usage_page: u16,
    pub usage: u16,
    pub interface_number: i32,
    pub manufacturer: Option<String>,
    pub product: Option<String>,
    pub path: String,
}

/// Complete firmware and hardware identity read from the keyboard.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeviceIdentity {
    pub vid: u16,
    pub pid: u16,
    pub dev_id: u32,
    pub model_name: String,
    pub usb_version: u16,
    pub rf_version: Option<u16>,
    pub mled_version: Option<u16>,
    pub oled_version: Option<u16>,
    pub flash_version: Option<u16>,
    pub supports_light_sync: bool,
    pub connection_mode: ConnectionMode,
    pub battery_pct: u8,
    pub is_online: bool,
    pub product_string: Option<String>,
    pub interface_path: String,
}

/// Apply the RY5088 checksum in-place to a 64-byte packet buffer.
pub fn apply_checksum(pkt: &mut [u8; 64], checksum: ChecksumKind) {
    match checksum {
        ChecksumKind::Bit7 => {
            let sum: u32 = pkt[0..7].iter().map(|&b| u32::from(b)).sum();
            pkt[7] = 0xFFu8.wrapping_sub((sum & 0xFF) as u8);
        }
        ChecksumKind::Bit8 => {
            let sum: u32 = pkt[0..8].iter().map(|&b| u32::from(b)).sum();
            pkt[8] = 0xFFu8.wrapping_sub((sum & 0xFF) as u8);
        }
        ChecksumKind::None => {}
    }
}

/// Verify whether a 64-byte packet satisfies the given RY5088 checksum mode.
pub fn verify_checksum(pkt: &[u8; 64], checksum: ChecksumKind) -> bool {
    match checksum {
        ChecksumKind::Bit7 => {
            let sum: u32 = pkt[0..7].iter().map(|&b| u32::from(b)).sum();
            pkt[7] == 0xFFu8.wrapping_sub((sum & 0xFF) as u8)
        }
        ChecksumKind::Bit8 => {
            let sum: u32 = pkt[0..8].iter().map(|&b| u32::from(b)).sum();
            pkt[8] == 0xFFu8.wrapping_sub((sum & 0xFF) as u8)
        }
        ChecksumKind::None => true,
    }
}

/// Map known RongYuan `dev_id` (`Opcode 0x8F`) values to human-readable GamaKay model names.
pub fn model_name_for_dev_id(dev_id: u32) -> &'static str {
    match dev_id {
        3138 => "GamaKay TK75 HE V2 (RY5088 Tri-Mode 8K)",
        3167 => "GamaKay TK75 HE V2 (DK82)",
        3590 => "GamaKay TK75 TMR / HE (ANSI)",
        3591 => "GamaKay TK75 TMR / HE (ISO)",
        3833 => "GamaKay TK75 HE V2 (V5)",
        3834 => "GamaKay TK75 HE V2 (ISO V5)",
        3693 => "GamaKay NS75",
        _ => "GamaKay RY5088 Compatible Keyboard",
    }
}

/// 2.4 GHz Dongle wireless status decoded from `Opcode 0xF7`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct DongleKeyboardStatus {
    pub is_can_read: bool,
    pub is_can_send: bool,
    pub is_online: bool,
    pub is_rf_boot: bool,
    pub battery_pct: u8,
}

/// Abstract HID communication channel so all protocol commands can be unit-tested offline
/// as well as executed against real USB / 2.4 GHz hardware.
pub trait HidChannel: Send {
    /// Active connection mode (`Usb`, `Dongle24G`, etc.).
    fn connection_mode(&self) -> ConnectionMode;

    /// Send a 64-byte Feature Report after encoding `checksum` and sleeping `post_delay_ms`.
    fn send_cmd(&mut self, pkt: &[u8], checksum: ChecksumKind, post_delay_ms: u64) -> Result<()>;

    /// Send a 64-byte Feature Report and read back the 64-byte Feature Report reply,
    /// verifying `reply[0] == pkt[0]`.
    fn query_cmd(
        &mut self,
        pkt: &[u8],
        checksum: ChecksumKind,
        send_delay_ms: u64,
        read_delay_ms: u64,
    ) -> Result<[u8; 64]>;

    /// Send a 64-byte Feature Report and read back a raw 64-byte data page (`0x8A`, `0x8B`, `0x90`, `0xE5`),
    /// where `reply[0..64]` contains raw payload bytes without an opcode echo header.
    fn query_raw_page(
        &mut self,
        pkt: &[u8],
        checksum: ChecksumKind,
        send_delay_ms: u64,
        read_delay_ms: u64,
    ) -> Result<[u8; 64]>;

    /// Poll a non-blocking 64-byte asynchronous input report from `MI_01` (`0xFFFF:0x0001`), if available.
    fn poll_event(&mut self) -> Result<Option<[u8; 64]>> {
        Ok(None)
    }

    /// Read current battery percentage `(0..=100)` and online flag.
    fn read_battery_status(&mut self) -> Result<(u8, bool)> {
        Ok((100, true))
    }

    /// USB `(VID, PID)` and OS device path metadata.
    fn transport_metadata(&self) -> (u16, u16, Option<String>, String) {
        (
            GAMAKAY_VID,
            TK75_HE_V2_PID,
            None,
            String::from("mock://tk75hev2"),
        )
    }
}

/// Live `hidapi` hardware transport supporting direct USB (`0x3151:0x5030`) and 2.4 GHz dongles.
pub struct HidTransport {
    config_dev: HidDevice,
    event_dev: Option<HidDevice>,
    mode: ConnectionMode,
    vid: u16,
    pid: u16,
    product_string: Option<String>,
    interface_path: String,
    dongle_selected_kb: bool,
}

impl HidTransport {
    /// Discover and open the first connected GamaKay RY5088 keyboard (preferring direct USB over 2.4 GHz).
    pub fn open_any() -> Result<Self> {
        let api = HidApi::new()?;

        // 1. Prefer direct USB connection on Usage Page 0xFFFF, Usage 0x0002 (MI_02)
        let mut usb_candidates: Vec<&DeviceInfo> = api
            .device_list()
            .filter(|d| {
                d.vendor_id() == GAMAKAY_VID
                    && KEYBOARD_PIDS.contains(&d.product_id())
                    && d.usage_page() == VENDOR_USAGE_PAGE
                    && d.usage() == CONFIG_USAGE
            })
            .collect();

        // Sort so TK75_HE_V2_PID (0x5030) comes first
        usb_candidates.sort_by_key(|d| {
            if d.product_id() == TK75_HE_V2_PID {
                0
            } else {
                1
            }
        });

        if let Some(info) = usb_candidates.first() {
            return Self::open_from_info(&api, info, ConnectionMode::Usb);
        }

        // 2. Fallback: Check 2.4 GHz wireless receivers
        for info in api.device_list() {
            if DONGLE_VID_PIDS.contains(&(info.vendor_id(), info.product_id()))
                && info.usage_page() == VENDOR_USAGE_PAGE
                && info.usage() == CONFIG_USAGE
                && let Ok(mut transport) =
                    Self::open_from_info(&api, info, ConnectionMode::Dongle24G)
                && let Ok(status) = transport.query_dongle_f7()
                && status.is_online
            {
                return Ok(transport);
            }
        }

        Err(ProtocolError::DeviceNotFound)
    }

    /// Discover and open ALL connected RongYuan/Akko (`0x3151`) keyboards (both direct USB and online 2.4 GHz dongles).
    pub fn open_all() -> Result<Vec<Self>> {
        let api = HidApi::new()?;
        let mut out = Vec::new();
        let mut seen_paths = std::collections::HashSet::new();

        // 1. Direct USB keyboards on Usage Page 0xFFFF, Usage 0x0002
        for info in api.device_list() {
            if info.vendor_id() == GAMAKAY_VID
                && KEYBOARD_PIDS.contains(&info.product_id())
                && info.usage_page() == VENDOR_USAGE_PAGE
                && info.usage() == CONFIG_USAGE
            {
                let path = info.path().to_string_lossy().into_owned();
                if seen_paths.insert(path)
                    && let Ok(transport) = Self::open_from_info(&api, info, ConnectionMode::Usb)
                {
                    out.push(transport);
                }
            }
        }

        // 2. 2.4 GHz wireless receivers
        for info in api.device_list() {
            if DONGLE_VID_PIDS.contains(&(info.vendor_id(), info.product_id()))
                && info.usage_page() == VENDOR_USAGE_PAGE
                && info.usage() == CONFIG_USAGE
            {
                let path = info.path().to_string_lossy().into_owned();
                if seen_paths.insert(path)
                    && let Ok(mut transport) =
                        Self::open_from_info(&api, info, ConnectionMode::Dongle24G)
                {
                    let f7_online = transport
                        .query_dongle_f7()
                        .map(|s| s.is_online)
                        .unwrap_or(false);
                    // Some Akko 2.4G receivers respond directly to 0x8F even when 0xF7 differs
                    if f7_online
                        || transport
                            .query_cmd(&[0x8F], ChecksumKind::Bit7, 10, 15)
                            .is_ok()
                    {
                        out.push(transport);
                    }
                }
            }
        }

        Ok(out)
    }

    /// Read-only enumeration of all connected `0x3151` (GamaKay/Akko) and `0x2516` (Cooler Master) HID interfaces.
    pub fn enumerate_hid_interfaces() -> Result<Vec<HidInterfaceSummary>> {
        let api = HidApi::new()?;
        let mut out = Vec::new();
        for info in api.device_list() {
            let vid = info.vendor_id();
            if vid == GAMAKAY_VID || vid == 0x347A || vid == 0x374A || vid == 0x2516 {
                out.push(HidInterfaceSummary {
                    vid,
                    pid: info.product_id(),
                    release_number: info.release_number(),
                    usage_page: info.usage_page(),
                    usage: info.usage(),
                    interface_number: info.interface_number(),
                    manufacturer: info.manufacturer_string().map(ToOwned::to_owned),
                    product: info.product_string().map(ToOwned::to_owned),
                    path: info.path().to_string_lossy().into_owned(),
                });
            }
        }
        Ok(out)
    }

    fn open_from_info(api: &HidApi, info: &DeviceInfo, mode: ConnectionMode) -> Result<Self> {
        let config_dev = info.open_device(api)?;
        let vid = info.vendor_id();
        let pid = info.product_id();
        let product_string = info.product_string().map(ToOwned::to_owned);
        let interface_path = info.path().to_string_lossy().into_owned();

        // Also try opening companion asynchronous event interface MI_01 (0xFFFF:0x0001) non-blocking
        let event_dev = api
            .device_list()
            .find(|d| {
                d.vendor_id() == vid
                    && d.product_id() == pid
                    && d.usage_page() == VENDOR_USAGE_PAGE
                    && d.usage() == EVENT_USAGE
            })
            .and_then(|d| d.open_device(api).ok());

        if let Some(ref ev) = event_dev {
            let _ = ev.set_blocking_mode(false);
        }

        debug!(
            vid = format!("0x{vid:04X}"),
            pid = format!("0x{pid:04X}"),
            ?mode,
            path = %interface_path,
            has_event_iface = event_dev.is_some(),
            "Opened GamaKay HID transport"
        );

        Ok(Self {
            config_dev,
            event_dev,
            mode,
            vid,
            pid,
            product_string,
            interface_path,
            dongle_selected_kb: false,
        })
    }

    fn raw_send_feature(&self, pkt64: &[u8; 64]) -> Result<()> {
        let mut report = [0u8; 65];
        report[0] = 0x00; // Report ID 0
        report[1..65].copy_from_slice(pkt64);
        trace!(
            opcode = format!("0x{:02X}", pkt64[0]),
            "HID send_feature_report"
        );
        self.config_dev.send_feature_report(&report)?;
        Ok(())
    }

    fn raw_get_feature(&self) -> Result<[u8; 64]> {
        let mut report = [0u8; 65];
        report[0] = 0x00; // Report ID 0
        let n = self.config_dev.get_feature_report(&mut report)?;
        let mut out = [0u8; 64];
        if n >= 65 {
            out.copy_from_slice(&report[1..65]);
        } else if n > 1 {
            let copy_len = (n - 1).min(64);
            out[..copy_len].copy_from_slice(&report[1..=copy_len]);
        }
        trace!(
            opcode = format!("0x{:02X}", out[0]),
            len = n,
            "HID get_feature_report"
        );
        Ok(out)
    }

    /// Query 2.4 GHz receiver status via `Opcode 0xF7` (`___dongleCheck24GStatusByF7`).
    pub fn query_dongle_f7(&mut self) -> Result<DongleKeyboardStatus> {
        let mut req = [0u8; 64];
        req[0] = 0xF7;
        thread::sleep(Duration::from_millis(10));
        self.raw_send_feature(&req)?;
        thread::sleep(Duration::from_millis(10));
        let r = self.raw_get_feature()?;
        let paired_mask = r[6];
        let kb_paired = paired_mask == 1 || paired_mask == 3;
        Ok(DongleKeyboardStatus {
            is_can_read: kb_paired && r[0] == 1,
            battery_pct: if kb_paired { r[1].min(100) } else { 0 },
            is_online: kb_paired && r[3] == 0,
            is_can_send: kb_paired && r[5] == 1,
            is_rf_boot: kb_paired && r[8] == 1,
        })
    }

    fn ensure_dongle_can_send(&mut self) -> Result<()> {
        for _ in 0..5 {
            thread::sleep(Duration::from_millis(40));
            let st = self.query_dongle_f7()?;
            if !st.is_online {
                return Err(ProtocolError::WirelessOffline);
            }
            if st.is_can_send {
                if !self.dongle_selected_kb {
                    let mut f6 = [0u8; 64];
                    f6[0] = 0xF6;
                    f6[1] = 0x0A; // 10 = keyboard target
                    thread::sleep(Duration::from_millis(10));
                    self.raw_send_feature(&f6)?;
                    self.dongle_selected_kb = true;
                }
                thread::sleep(Duration::from_millis(10));
                return Ok(());
            }
        }
        Err(ProtocolError::DeviceRefused(
            "2.4 GHz dongle busy (isCanSend=false)".into(),
        ))
    }

    fn ensure_dongle_can_read(&mut self) -> Result<()> {
        for _ in 0..5 {
            thread::sleep(Duration::from_millis(40));
            let st = self.query_dongle_f7()?;
            if st.is_can_read {
                let mut fc = [0u8; 64];
                fc[0] = 0xFC;
                thread::sleep(Duration::from_millis(10));
                self.raw_send_feature(&fc)?;
                thread::sleep(Duration::from_millis(10));
                return Ok(());
            }
        }
        Err(ProtocolError::DeviceRefused(
            "2.4 GHz dongle read timeout (isCanRead=false)".into(),
        ))
    }
}

impl HidChannel for HidTransport {
    fn connection_mode(&self) -> ConnectionMode {
        self.mode
    }

    fn send_cmd(&mut self, pkt: &[u8], checksum: ChecksumKind, post_delay_ms: u64) -> Result<()> {
        let mut buf = [0u8; 64];
        let copy_len = pkt.len().min(64);
        buf[..copy_len].copy_from_slice(&pkt[..copy_len]);
        apply_checksum(&mut buf, checksum);

        if self.mode == ConnectionMode::Dongle24G {
            self.ensure_dongle_can_send()?;
        }

        self.raw_send_feature(&buf)?;
        if post_delay_ms > 0 {
            thread::sleep(Duration::from_millis(post_delay_ms));
        }
        Ok(())
    }

    fn query_cmd(
        &mut self,
        pkt: &[u8],
        checksum: ChecksumKind,
        send_delay_ms: u64,
        read_delay_ms: u64,
    ) -> Result<[u8; 64]> {
        let expected_opcode = pkt.first().copied().unwrap_or(0);
        let reply = self.query_raw_page(pkt, checksum, send_delay_ms, read_delay_ms)?;
        if reply[0] != expected_opcode {
            return Err(ProtocolError::OpcodeMismatch {
                expected: expected_opcode,
                actual: reply[0],
            });
        }
        Ok(reply)
    }

    fn query_raw_page(
        &mut self,
        pkt: &[u8],
        checksum: ChecksumKind,
        send_delay_ms: u64,
        read_delay_ms: u64,
    ) -> Result<[u8; 64]> {
        if send_delay_ms > 0 {
            thread::sleep(Duration::from_millis(send_delay_ms));
        }
        self.send_cmd(pkt, checksum, read_delay_ms)?;

        if self.mode == ConnectionMode::Dongle24G {
            self.ensure_dongle_can_read()?;
        }

        self.raw_get_feature()
    }

    fn poll_event(&mut self) -> Result<Option<[u8; 64]>> {
        let Some(ref ev) = self.event_dev else {
            return Ok(None);
        };
        let mut buf = [0u8; 65];
        let n = ev.read(&mut buf)?;
        if n == 0 {
            return Ok(None);
        }
        let mut out = [0u8; 64];
        if n == 64 {
            out.copy_from_slice(&buf[..64]);
        } else {
            let start = usize::from(buf[0] == 0x00 && n == 65);
            let copy_len = (n - start).min(64);
            out[..copy_len].copy_from_slice(&buf[start..start + copy_len]);
        }
        Ok(Some(out))
    }

    fn read_battery_status(&mut self) -> Result<(u8, bool)> {
        match self.mode {
            ConnectionMode::Usb => Ok((100, true)),
            ConnectionMode::Dongle24G => {
                let st = self.query_dongle_f7()?;
                Ok((st.battery_pct, st.is_online))
            }
            _ => Ok((100, true)),
        }
    }

    fn transport_metadata(&self) -> (u16, u16, Option<String>, String) {
        (
            self.vid,
            self.pid,
            self.product_string.clone(),
            self.interface_path.clone(),
        )
    }
}

/// Deterministic in-memory mock HID channel for unit tests.
#[derive(Default)]
pub struct MockTransport {
    pub sent_packets: Vec<[u8; 64]>,
    pub queued_replies: VecDeque<[u8; 64]>,
    pub queued_events: VecDeque<[u8; 64]>,
}

impl MockTransport {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn push_reply(&mut self, reply: [u8; 64]) {
        self.queued_replies.push_back(reply);
    }
}

impl HidChannel for MockTransport {
    fn connection_mode(&self) -> ConnectionMode {
        ConnectionMode::Mock
    }

    fn send_cmd(&mut self, pkt: &[u8], checksum: ChecksumKind, _post_delay_ms: u64) -> Result<()> {
        let mut buf = [0u8; 64];
        let len = pkt.len().min(64);
        buf[..len].copy_from_slice(&pkt[..len]);
        apply_checksum(&mut buf, checksum);
        self.sent_packets.push(buf);
        Ok(())
    }

    fn query_cmd(
        &mut self,
        pkt: &[u8],
        checksum: ChecksumKind,
        send_delay_ms: u64,
        read_delay_ms: u64,
    ) -> Result<[u8; 64]> {
        let expected = pkt.first().copied().unwrap_or(0);
        let reply = self.query_raw_page(pkt, checksum, send_delay_ms, read_delay_ms)?;
        if reply[0] != expected {
            return Err(ProtocolError::OpcodeMismatch {
                expected,
                actual: reply[0],
            });
        }
        Ok(reply)
    }

    fn query_raw_page(
        &mut self,
        pkt: &[u8],
        checksum: ChecksumKind,
        _send_delay_ms: u64,
        _read_delay_ms: u64,
    ) -> Result<[u8; 64]> {
        self.send_cmd(pkt, checksum, 0)?;
        self.queued_replies
            .pop_front()
            .ok_or_else(|| ProtocolError::DeviceRefused("MockTransport reply queue empty".into()))
    }

    fn poll_event(&mut self) -> Result<Option<[u8; 64]>> {
        Ok(self.queued_events.pop_front())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_bit7_bootloader_enter_checksum() {
        // From PROTOCOL_RY5088.md: [0x7F, 0x55, 0xAA, 0x55, 0xAA, 0x00, 0x00] -> Bit7 checksum 0x82
        let mut pkt = [0u8; 64];
        pkt[0] = 0x7F;
        pkt[1] = 0x55;
        pkt[2] = 0xAA;
        pkt[3] = 0x55;
        pkt[4] = 0xAA;
        apply_checksum(&mut pkt, ChecksumKind::Bit7);
        assert_eq!(pkt[7], 0x82);
        assert!(verify_checksum(&pkt, ChecksumKind::Bit7));
    }

    #[test]
    fn test_bit8_led_param_checksum() {
        let mut pkt = [0u8; 64];
        pkt[0] = 0x07; // SET_LEDPARAM
        pkt[1] = 1; // AlwaysOn
        pkt[2] = 2; // Speed
        pkt[3] = 4; // Brightness
        pkt[4] = 7; // Normal single color
        pkt[5] = 0x00;
        pkt[6] = 0xFF;
        pkt[7] = 0x80; // Blue channel sits in pkt[7], so checksum MUST be at pkt[8]!
        apply_checksum(&mut pkt, ChecksumKind::Bit8);
        assert_eq!(pkt[7], 0x80, "Bit8 must not overwrite Blue byte at pkt[7]");
        let sum8: u32 = pkt[0..8].iter().map(|&b| u32::from(b)).sum();
        assert_eq!(pkt[8], 0xFFu8.wrapping_sub((sum8 & 0xFF) as u8));
        assert!(verify_checksum(&pkt, ChecksumKind::Bit8));
    }
}
