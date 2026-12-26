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
