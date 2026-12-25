//! High-level `GamakayDevice` controller uniting all `RY5088` (`TK75 HE V2 ISO`) subsystems.

pub mod ha_open;
pub mod keymap_macro;
pub mod lighting;
pub mod magnetism;
pub mod screen;

use std::thread;
use std::time::Duration;

use crate::commands::ha_open::{HaKeyEvent, HaZoneOverlay};
use crate::commands::keymap_macro::{
    CMD_GET_AUTOOSEN, CMD_GET_DEBOUNCE, CMD_GET_FN, CMD_GET_KBOPTION, CMD_GET_KEYMATRIX,
    CMD_GET_MACRO, CMD_GET_PROFILE, CMD_GET_REPORT_RATE, CMD_GET_SLEEPTIME, CMD_SET_AUTOOSEN,
    CMD_SET_DEBOUNCE, CMD_SET_KBOPTION, CMD_SET_MACRO, CMD_SET_PROFILE, CMD_SET_REPORT_RATE,
    CMD_SET_SLEEPTIME, KeyAssignment, KeyboardOptions, MacroDefinition, OsMode, PollingRate,
    SleepTimers, encode_set_single_fn_key, encode_set_single_key,
};
use crate::commands::lighting::{
    CMD_GET_LEDONOFF, CMD_GET_LEDPARAM, CMD_GET_SLEDPARAM, LightSetting, MainLightEffect, Rgb,
    SideLightSetting, decode_get_light_setting, decode_get_side_light_setting,
    encode_set_light_setting, encode_set_side_light_setting, encode_sync_color_packets,
    encode_user_gif_frame, encode_user_pic_packets,
};
use crate::commands::magnetism::{
    CMD_SET_MAGNETISM_CAL_MAX, CMD_SET_MAGNETISM_CAL_ZERO, CMD_SET_MAGNETISM_REPORT,
    KeyMagnetismConfig, KeyMagnetismMode, LiveKeySample, SwitchType, decode_u8_slot_pages,
    decode_u16_slot_pages, encode_get_magnetism_page, encode_single_key_magnetism_update,
    encode_snap_tap_pair, subcmd, supports_top_deadzone, travel_multiplier,
};
use crate::commands::screen::{
    CMD_GET_MLED_VERSION, CMD_GET_OLED_VERSION, CMD_SET_OLEDLANGUAGE, RtcTimestamp,
    ScreenSystemInfo, encode_tft_data_chunks, encode_tft_upload_handshake,
};
use crate::layout_tk75_iso::{MATRIX_SLOTS, RGB_STREAM_SLOTS, physical_led_keys};
use crate::transport::{
    ChecksumKind, ConnectionMode, DeviceIdentity, HidChannel, HidTransport, ProtocolError, Result,
    model_name_for_dev_id,
};

pub const CMD_GET_RF_VERSION: u8 = 0x80;
pub const CMD_GET_USB_VERSION: u8 = 0x8F;

const VENDOR_WRITE_SETTLE_MS: u64 = 100;

/// High-level driver handle for a GamaKay TK75 HE V2 (or compatible RY5088) keyboard.
pub struct GamakayDevice<T: HidChannel = HidTransport> {
    channel: T,
    cached_usb_ver: u16,
    cached_rf_ver: Option<u16>,
}

impl GamakayDevice<HidTransport> {
    /// Discover and open any connected GamaKay / Akko RY5088 keyboard over USB or 2.4 GHz receiver.
    pub fn open() -> Result<Self> {
        let transport = HidTransport::open_any()?;
        Self::from_channel(transport)
    }

    /// Discover and open ALL connected GamaKay / Akko RY5088 keyboards over USB or 2.4 GHz receivers.
    pub fn open_all() -> Result<Vec<Self>> {
        let transports = HidTransport::open_all()?;
        transports.into_iter().map(Self::from_channel).collect()
    }
}

impl<T: HidChannel> GamakayDevice<T> {
    pub fn from_channel(channel: T) -> Result<Self> {
        Ok(Self {
            channel,
            cached_usb_ver: 0x0506,
            cached_rf_ver: None,
        })
    }

    pub fn channel_mut(&mut self) -> &mut T {
        &mut self.channel
    }

    /// Read full hardware & firmware identity (`0x8F`, `0x80`, `0xAE`, `0xAD`, plus battery).
    pub fn read_identity(&mut self) -> Result<DeviceIdentity> {
        let usb_reply =
            self.channel
                .query_cmd(&[CMD_GET_USB_VERSION], ChecksumKind::Bit7, 10, 15)?;
        let dev_id = u32::from_le_bytes([usb_reply[1], usb_reply[2], usb_reply[3], usb_reply[4]]);
        let usb_version = u16::from_le_bytes([usb_reply[7], usb_reply[8]]);
        let supports_light_sync =
            self.channel.connection_mode() == ConnectionMode::Usb && usb_reply[11] == 1;

        let rf_version = self
            .channel
            .query_cmd(&[CMD_GET_RF_VERSION], ChecksumKind::Bit7, 10, 15)
            .ok()
            .and_then(|r| {
                let v = u16::from_le_bytes([r[1], r[2]]);
                (v != 0).then_some(v)
            });

        let mled_version = self
            .channel
            .query_cmd(&[CMD_GET_MLED_VERSION], ChecksumKind::Bit7, 10, 15)
            .ok()
            .and_then(|r| {
                let v = u16::from_le_bytes([r[1], r[2]]);
                (v != 0).then_some(v)
            });

        let (oled_version, flash_version) = self
            .channel
            .query_cmd(&[CMD_GET_OLED_VERSION], ChecksumKind::Bit7, 10, 15)
            .ok()
            .map(|r| {
                let ov = u16::from_le_bytes([r[1], r[2]]);
                let fv = u16::from_le_bytes([r[3], r[4]]);
                ((ov != 0).then_some(ov), (fv != 0).then_some(fv))
            })
            .unwrap_or((None, None));

        self.cached_usb_ver = usb_version;
        self.cached_rf_ver = rf_version;

        let (battery_pct, is_online) = self.channel.read_battery_status()?;
        let (vid, pid, product_string, interface_path) = self.channel.transport_metadata();

        Ok(DeviceIdentity {
            vid,
            pid,
            dev_id,
            model_name: model_name_for_dev_id(dev_id).to_owned(),
            usb_version,
            rf_version,
            mled_version,
            oled_version,
            flash_version,
            supports_light_sync,
            connection_mode: self.channel.connection_mode(),
            battery_pct,
            is_online,
            product_string,
            interface_path,
        })
    }

    // -------------------------------------------------------------------------
    // Profiles, Polling Rate, Debounce, Options & Sleep Timers
    // -------------------------------------------------------------------------

    pub fn get_profile(&mut self) -> Result<u8> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_PROFILE], ChecksumKind::Bit7, 10, 10)?;
        Ok(r[1])
    }

    pub fn set_profile(&mut self, profile: u8) -> Result<()> {
        if profile > 3 {
            return Err(ProtocolError::InvalidParameter(
                "Profile index must be 0..=3".into(),
            ));
        }
        self.channel.send_cmd(
            &[CMD_SET_PROFILE, profile],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    pub fn get_polling_rate(&mut self) -> Result<PollingRate> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_REPORT_RATE], ChecksumKind::Bit7, 10, 10)?;
        PollingRate::from_wire(r[2]).ok_or_else(|| {
            ProtocolError::DeviceRefused(format!("Unknown polling rate byte {}", r[2]))
        })
    }

    pub fn set_polling_rate(&mut self, rate: PollingRate) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_REPORT_RATE, 0, rate.to_wire()],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    pub fn get_debounce_ms(&mut self) -> Result<u8> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_DEBOUNCE], ChecksumKind::Bit7, 10, 10)?;
        Ok(r[1])
    }

    pub fn set_debounce_ms(&mut self, ms: u8) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_DEBOUNCE, ms],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    pub fn get_keyboard_options(&mut self) -> Result<KeyboardOptions> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_KBOPTION], ChecksumKind::Bit7, 10, 10)?;
        Ok(KeyboardOptions {
            os_mode: OsMode::from_wire(r[1]),
            fn_layer: r[2],
            anti_mistouch: r[3] != 0,
            rt_stability_ms: if r[4] > 5 { 0 } else { r[4] * 25 },
            wasd_arrow_swap: r[5] == 1,
        })
    }

    pub fn set_keyboard_options(&mut self, opts: KeyboardOptions) -> Result<()> {
        let pkt = [
            CMD_SET_KBOPTION,
            opts.os_mode as u8,
            opts.fn_layer,
            u8::from(opts.anti_mistouch),
            (opts.rt_stability_ms / 25).min(5),
            u8::from(opts.wasd_arrow_swap),
        ];
        self.channel
            .send_cmd(&pkt, ChecksumKind::Bit7, VENDOR_WRITE_SETTLE_MS)
    }

    pub fn get_sleep_timers(&mut self) -> Result<SleepTimers> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_SLEEPTIME], ChecksumKind::Bit7, 10, 10)?;
        Ok(SleepTimers {
            bt_idle_sec: u16::from_le_bytes([r[8], r[9]]),
            dongle_24g_idle_sec: u16::from_le_bytes([r[10], r[11]]),
            bt_deep_sec: u16::from_le_bytes([r[12], r[13]]),
            dongle_24g_deep_sec: u16::from_le_bytes([r[14], r[15]]),
        })
    }

    pub fn set_sleep_timers(&mut self, timers: SleepTimers) -> Result<()> {
        let mut pkt = [0u8; 64];
        pkt[0] = CMD_SET_SLEEPTIME;
        pkt[8..10].copy_from_slice(&timers.bt_idle_sec.to_le_bytes());
        pkt[10..12].copy_from_slice(&timers.dongle_24g_idle_sec.to_le_bytes());
        pkt[12..14].copy_from_slice(&timers.bt_deep_sec.to_le_bytes());
        pkt[14..16].copy_from_slice(&timers.dongle_24g_deep_sec.to_le_bytes());
        self.channel
            .send_cmd(&pkt, ChecksumKind::Bit7, VENDOR_WRITE_SETTLE_MS)
    }

    pub fn get_auto_os_detection(&mut self) -> Result<bool> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_AUTOOSEN], ChecksumKind::Bit7, 10, 10)?;
        Ok(r[1] == 1)
    }

    pub fn set_auto_os_detection(&mut self, enabled: bool) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_AUTOOSEN, u8::from(enabled)],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    // -------------------------------------------------------------------------
    // Lighting & 60 Hz Zero-Flash-Wear RAM RGB Sync (Opcode 0x0F)
    // -------------------------------------------------------------------------

    pub fn get_led_power_save(&mut self) -> Result<bool> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_LEDONOFF], ChecksumKind::Bit7, 10, 10)?;
        Ok(r[1] == 1)
    }

    pub fn get_light_setting(&mut self) -> Result<LightSetting> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_LEDPARAM], ChecksumKind::Bit7, 10, 10)?;
        decode_get_light_setting(&r)
    }

    pub fn set_light_setting(&mut self, cfg: &LightSetting) -> Result<()> {
        let (pkt, csum) = encode_set_light_setting(cfg);
        self.channel.send_cmd(&pkt, csum, VENDOR_WRITE_SETTLE_MS)
    }

    pub fn get_side_light_setting(&mut self) -> Result<SideLightSetting> {
        let r = self
            .channel
            .query_cmd(&[CMD_GET_SLEDPARAM], ChecksumKind::Bit7, 10, 10)?;
        decode_get_side_light_setting(&r)
    }

    pub fn set_side_light_setting(&mut self, cfg: &SideLightSetting) -> Result<()> {
        let (pkt, csum) = encode_set_side_light_setting(cfg);
        self.channel.send_cmd(&pkt, csum, VENDOR_WRITE_SETTLE_MS)
    }

    /// Switch the keyboard into `MainLightEffect::ScreenColor` (`mode 21`) if not already active,
    /// enabling real-time 60 Hz RAM RGB streaming via [`Self::stream_ram_rgb`].
    pub fn enter_ram_rgb_sync_mode(&mut self, brightness: u8) -> Result<()> {
        let current = self.get_light_setting().ok();
        if let Some(c) = current
            && c.effect == MainLightEffect::ScreenColor
            && c.brightness == brightness.min(4)
        {
            return Ok(());
        }
        let cfg = LightSetting {
            effect: MainLightEffect::ScreenColor,
            speed: 4,
            brightness: brightness.min(4),
            option: 0,
            dazzle: false,
            color: Rgb::BLACK,
        };
        self.set_light_setting(&cfg)
    }

    /// Stream a full 126-slot per-key RGB frame directly to MCU SRAM (`Opcode 0x0F`, **zero Flash wear**).
    pub fn stream_ram_rgb(&mut self, slots: &[Rgb; RGB_STREAM_SLOTS]) -> Result<()> {
        let pkts = encode_sync_color_packets(slots);
        for pkt in &pkts {
            self.channel.send_cmd(pkt, ChecksumKind::Bit7, 0)?;
        }
        Ok(())
    }

    /// Save a static custom per-key RGB layer (`0..=4`) to keyboard Flash (`Opcode 0x0C`).
    pub fn save_user_pic_layer(
        &mut self,
        layer: u8,
        slots: &[Rgb; RGB_STREAM_SLOTS],
    ) -> Result<()> {
        let pkts = encode_user_pic_packets(layer, slots);
        for pkt in &pkts {
            self.channel.send_cmd(pkt, ChecksumKind::Bit7, 10)?;
        }
        thread::sleep(Duration::from_millis(VENDOR_WRITE_SETTLE_MS));
        Ok(())
    }

    /// Upload a per-key animated GIF frame (`Opcode 0x12`).
    pub fn upload_user_gif_frame(
        &mut self,
        current_frame: u8,
        total_frames: u8,
        frame_delay_ms: u16,
        slots: &[Rgb; RGB_STREAM_SLOTS],
    ) -> Result<()> {
        let pkts = encode_user_gif_frame(current_frame, total_frames, frame_delay_ms, slots);
        for pkt in &pkts {
            self.channel.send_cmd(pkt, ChecksumKind::Bit7, 5)?;
        }
        Ok(())
    }

    // -------------------------------------------------------------------------
    // Keymatrix, Fn Layer & Hardware Macros
    // -------------------------------------------------------------------------

    /// Read the complete 512-byte (`128 × 4-byte`) keymap matrix for `profile` (`0..=3`).
    pub fn get_key_matrix(&mut self, profile: u8, sub_layer: u8) -> Result<[u8; 512]> {
        let mut out = [0u8; 512];
        for page in 0..8u8 {
            let req = [CMD_GET_KEYMATRIX, profile.min(3), 0xFF, page, sub_layer];
            let r = self
                .channel
                .query_raw_page(&req, ChecksumKind::Bit7, 10, 10)?;
            let start = usize::from(page) * 64;
            out[start..start + 64].copy_from_slice(&r);
        }
        Ok(out)
    }

    pub fn set_single_key(
        &mut self,
        profile: u8,
        matrix_slot: u8,
        assignment: KeyAssignment,
    ) -> Result<()> {
        let pkt = encode_set_single_key(profile, matrix_slot, true, 0, assignment)?;
        self.channel
            .send_cmd(&pkt, ChecksumKind::Bit7, VENDOR_WRITE_SETTLE_MS)
    }

    pub fn get_fn_matrix(&mut self, os_mode: OsMode, fn_layer: u8) -> Result<[u8; 512]> {
        let mut out = [0u8; 512];
        for page in 0..8u8 {
            let req = [CMD_GET_FN, os_mode as u8, fn_layer, 0xFF, page];
            let r = self
                .channel
                .query_raw_page(&req, ChecksumKind::Bit7, 10, 10)?;
            let start = usize::from(page) * 64;
            out[start..start + 64].copy_from_slice(&r);
        }
        Ok(out)
    }

    pub fn set_single_fn_key(
        &mut self,
        os_mode: OsMode,
        fn_layer: u8,
        matrix_slot: u8,
        assignment: KeyAssignment,
    ) -> Result<()> {
        let pkt = encode_set_single_fn_key(os_mode, fn_layer, matrix_slot, assignment)?;
        self.channel
            .send_cmd(&pkt, ChecksumKind::Bit7, VENDOR_WRITE_SETTLE_MS)
    }

    pub fn get_macro(&mut self, macro_index: u8) -> Result<MacroDefinition> {
        let mut raw = Vec::with_capacity(256);
        for page in 0..4u8 {
            let req = [CMD_GET_MACRO, macro_index, page];
            let r = self
                .channel
                .query_raw_page(&req, ChecksumKind::Bit7, 10, 10)?;
            raw.extend_from_slice(&r);
            if r.windows(4).any(|w| w == [0, 0, 0, 0]) {
                break;
            }
        }
        Ok(MacroDefinition::from_bytes(&raw))
    }

    pub fn set_macro(&mut self, macro_index: u8, def: &MacroDefinition) -> Result<()> {
        let buf = def.to_bytes()?;
        let active_pages = (0..5usize)
            .filter(|&p| {
                let s = p * 56;
                let e = (s + 56).min(buf.len());
                buf[s..e].iter().any(|&b| b != 0)
            })
            .count()
            .max(1);

        for page in 0..active_pages {
            let mut pkt = [0u8; 64];
            pkt[0] = CMD_SET_MACRO;
            pkt[1] = macro_index;
            pkt[2] = page as u8;
            pkt[3] = 56;
            pkt[4] = u8::from(page + 1 == active_pages);
            let s = page * 56;
            let e = (s + 56).min(buf.len());
            pkt[8..8 + (e - s)].copy_from_slice(&buf[s..e]);
            self.channel.send_cmd(&pkt, ChecksumKind::Bit7, 10)?;
        }
        thread::sleep(Duration::from_millis(VENDOR_WRITE_SETTLE_MS));
        Ok(())
    }

    // -------------------------------------------------------------------------
    // Hall-Effect Magnetism Engine (Actuation, RT, DKS, MT, Snap-Tap, Live Travel)
    // -------------------------------------------------------------------------

    fn read_mag_u16(&mut self, sub_op: u8, fast: bool) -> Result<[u16; MATRIX_SLOTS]> {
        let delay = if fast { 1 } else { 10 };
        let mut pages = [[0u8; 64]; 4];
        for (i, page_buf) in pages.iter_mut().enumerate() {
            let req = encode_get_magnetism_page(sub_op, i as u8);
            *page_buf = self
                .channel
                .query_raw_page(&req, ChecksumKind::Bit7, delay, delay)?;
        }
        Ok(decode_u16_slot_pages(&pages))
    }

    fn read_mag_u8(&mut self, sub_op: u8) -> Result<[u8; MATRIX_SLOTS]> {
        let mut pages = [[0u8; 64]; 2];
        for (i, page_buf) in pages.iter_mut().enumerate() {
            let req = encode_get_magnetism_page(sub_op, i as u8);
            *page_buf = self
                .channel
                .query_raw_page(&req, ChecksumKind::Bit7, 10, 10)?;
        }
        Ok(decode_u8_slot_pages(&pages))
    }

    /// Read full Hall-Effect configuration for all 82 physical keys on the TK75 HE V2.
    pub fn get_all_magnetism_configs(&mut self) -> Result<Vec<KeyMagnetismConfig>> {
        let mult = f32::from(travel_multiplier(self.cached_usb_ver, self.cached_rf_ver));
        let has_top_dz = supports_top_deadzone(self.cached_usb_ver, self.cached_rf_ver);

        let modes_raw = self.read_mag_u8(subcmd::KEY_MODE)?;
        let press_raw = self.read_mag_u16(subcmd::PRESS_TRAVEL, false)?;
        let lift_raw = self.read_mag_u16(subcmd::LIFT_TRAVEL, false)?;
        let deadzone_raw = self.read_mag_u16(subcmd::BOTTOM_DEADZONE, false)?;

        let any_rt = modes_raw.iter().any(|&b| (b & 0x80) != 0);
        let rt_press_raw = if any_rt {
            self.read_mag_u16(subcmd::RT_PRESS_TRAVEL, false)?
        } else {
            [0u16; MATRIX_SLOTS]
        };
        let rt_lift_raw = if any_rt {
            self.read_mag_u16(subcmd::RT_LIFT_TRAVEL, false)?
        } else {
            [0u16; MATRIX_SLOTS]
        };

        let any_snap = modes_raw.iter().any(|&b| (b & 0x7F) == 7);
        let snap_raw = if any_snap {
            self.read_mag_u8(subcmd::SNAP_TAP_PARTNER)?
        } else {
            [0u8; MATRIX_SLOTS]
        };

        let top_dz_raw = if has_top_dz {
            self.read_mag_u8(subcmd::TOP_DEADZONE)
                .unwrap_or([0u8; MATRIX_SLOTS])
        } else {
            [0u8; MATRIX_SLOTS]
        };

        let switch_raw = self
            .read_mag_u8(subcmd::SWITCH_TYPE)
            .unwrap_or([0u8; MATRIX_SLOTS]);

        let mut out = Vec::with_capacity(82);
        for key in physical_led_keys() {
            let s = usize::from(key.matrix_slot);
            let (mode, rapid_trigger) = KeyMagnetismMode::from_byte(modes_raw[s]);
            out.push(KeyMagnetismConfig {
                matrix_slot: key.matrix_slot,
                key_id: key.id.to_owned(),
                mode,
                rapid_trigger,
                actuation_mm: f32::from(press_raw[s]) / mult,
                release_mm: f32::from(lift_raw[s]) / mult,
                rt_press_mm: f32::from(rt_press_raw[s]) / mult,
                rt_lift_mm: f32::from(rt_lift_raw[s]) / mult,
                bottom_deadzone_mm: f32::from(deadzone_raw[s]) / mult,
                top_deadzone_mm: f32::from(top_dz_raw[s]) / mult,
                dks_travel_mm: 1.5,
                dks_triggers: [0; 4],
                mt_time_ms: 200,
                snap_partner_slot: (mode == KeyMagnetismMode::SnapTap).then_some(snap_raw[s]),
                switch_type: SwitchType::from_id(switch_raw[s]),
            });
        }
        Ok(out)
    }

    /// Update actuation, Rapid Trigger, deadzone, and mode for a single key (`Opcode 0x65`).
    pub fn set_single_key_magnetism(&mut self, cfg: &KeyMagnetismConfig) -> Result<()> {
        let mult = travel_multiplier(self.cached_usb_ver, self.cached_rf_ver);
        let has_top_dz = supports_top_deadzone(self.cached_usb_ver, self.cached_rf_ver);
        let pkts = encode_single_key_magnetism_update(cfg, mult, has_top_dz)?;
        for pkt in &pkts {
            self.channel.send_cmd(pkt, ChecksumKind::Bit7, 10)?;
        }
        thread::sleep(Duration::from_millis(VENDOR_WRITE_SETTLE_MS));
        Ok(())
    }

    /// Configure a `Snap-Tap (SOCD)` opposed key pair (e.g. `KeyA` + `KeyD`).
    pub fn set_snap_tap_pair(&mut self, slot_a: u8, slot_b: u8, rapid_trigger: bool) -> Result<()> {
        let pkts = encode_snap_tap_pair(slot_a, slot_b, rapid_trigger, rapid_trigger)?;
        for pkt in &pkts {
            self.channel.send_cmd(pkt, ChecksumKind::Bit7, 10)?;
        }
        thread::sleep(Duration::from_millis(VENDOR_WRITE_SETTLE_MS));
        Ok(())
    }

    /// Enable or disable live analog travel sensor streaming (`Opcode 0x1B`).
    pub fn set_live_travel_reporting(&mut self, enabled: bool) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_MAGNETISM_REPORT, u8::from(enabled)],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    /// Poll real-time pressed travel (in `mm`) across all 82 Hall-Effect keys (`subcmd 254`).
    pub fn read_live_travel_samples(&mut self) -> Result<Vec<LiveKeySample>> {
        let mult = f32::from(travel_multiplier(self.cached_usb_ver, self.cached_rf_ver));
        let travels = self.read_mag_u16(subcmd::LIVE_TRAVEL, true)?;
        let mut samples = Vec::with_capacity(82);
        for key in physical_led_keys() {
            let s = usize::from(key.matrix_slot);
            samples.push(LiveKeySample {
                matrix_slot: key.matrix_slot,
                key_id: key.id,
                label: key.label,
                travel_mm: f32::from(travels[s]) / mult,
                raw_flux: travels[s],
            });
        }
        Ok(samples)
    }

    pub fn set_zero_calibration(&mut self, active: bool) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_MAGNETISM_CAL_ZERO, u8::from(active)],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    pub fn set_max_calibration(&mut self, active: bool) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_MAGNETISM_CAL_MAX, u8::from(active)],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    // -------------------------------------------------------------------------
    // 128×128 TFT LCD Screen (Clock 0x28, SysInfo 0x22, RGB565 Upload 0xA5/0x25)
    // -------------------------------------------------------------------------

    /// Sync RTC date/time to the TFT screen (`Opcode 0x28`, zero-wait RAM command).
    pub fn sync_screen_clock(&mut self, ts: RtcTimestamp) -> Result<()> {
        let pkt = ts.encode_packet();
        self.channel.send_cmd(&pkt, ChecksumKind::Bit7, 10)
    }

    /// Push live host / Home Assistant telemetry to the TFT screen (`Opcode 0x22`, RAM command).
    pub fn push_screen_system_info(&mut self, info: ScreenSystemInfo) -> Result<()> {
        let pkt = info.encode_packet();
        self.channel.send_cmd(&pkt, ChecksumKind::Bit7, 10)
    }

    pub fn set_screen_language_english(&mut self, english: bool) -> Result<()> {
        self.channel.send_cmd(
            &[CMD_SET_OLEDLANGUAGE, u8::from(english)],
            ChecksumKind::Bit7,
            VENDOR_WRITE_SETTLE_MS,
        )
    }

    /// Upload a `128×128` `RGB565` image frame to SPI Flash slot `0..=4` (`0xA5` + `0x25`).
    pub fn upload_tft_rgb565_frame(
        &mut self,
        slot: u8,
        current_frame: u8,
        total_frames: u8,
        frame_delay_ticks: u8,
        rgb565_data: &[u8],
    ) -> Result<()> {
        let handshake = encode_tft_upload_handshake(
            slot,
            current_frame,
            total_frames,
            frame_delay_ticks,
            rgb565_data.len(),
        );
        let mut ready = false;
        for _ in 0..10 {
            if let Ok(r) = self
                .channel
                .query_cmd(&handshake, ChecksumKind::Bit7, 10, 100)
                && r[1] == 1
            {
                ready = true;
                break;
            }
            thread::sleep(Duration::from_millis(10));
        }
        if !ready {
            return Err(ProtocolError::DeviceRefused(
                "TFT LCD controller did not acknowledge 0xA5 upload handshake".into(),
            ));
        }
        thread::sleep(Duration::from_millis(10));

        let chunks =
            encode_tft_data_chunks(current_frame, total_frames, frame_delay_ticks, rgb565_data);
        for pkt in &chunks {
            self.channel.send_cmd(pkt, ChecksumKind::Bit7, 2)?;
        }
        Ok(())
    }

    // -------------------------------------------------------------------------
    // Open Home Assistant HID Sub-Protocol (0xB0..0xB4)
    // -------------------------------------------------------------------------

    pub fn send_ha_zone_overlay(&mut self, overlay: &HaZoneOverlay) -> Result<()> {
        let pkt = overlay.encode_packet();
        self.channel.send_cmd(&pkt, ChecksumKind::Bit7, 0)
    }

    pub fn poll_ha_key_event(&mut self) -> Result<Option<HaKeyEvent>> {
        let Some(raw) = self.channel.poll_event()? else {
            return Ok(None);
        };
        Ok(HaKeyEvent::decode_packet(&raw))
    }
}
