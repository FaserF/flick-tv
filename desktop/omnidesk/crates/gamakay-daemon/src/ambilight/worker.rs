use super::*;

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

                include!("worker_frame.rs");

                let elapsed = start_time.elapsed();
                if elapsed < frame_duration {
                    thread::sleep(frame_duration - elapsed);
                }
            }
        })
        .expect("Failed to spawn ambilight worker");
}

