use super::*;

#[derive(Default)]
pub(super) struct BorderTracker {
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
pub(super) struct DxgiScreenCapture {
    device: ID3D11Device,
    context: ID3D11DeviceContext,
    duplication: IDXGIOutputDuplication,
    staging: Option<(ID3D11Texture2D, u32, u32)>,
    border_tracker: BorderTracker,
}

impl DxgiScreenCapture {
    pub(super) fn try_new() -> Option<Self> {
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

    pub(super) fn capture_edges_and_glow(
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
pub(super) struct GdiScreenCapture {
    w: usize,
    h: usize,
    bits: *mut u8,
    mem_dc: windows::Win32::Graphics::Gdi::HDC,
    bmp: windows::Win32::Graphics::Gdi::HBITMAP,
    border_tracker: BorderTracker,
}

unsafe impl Send for GdiScreenCapture {}

impl GdiScreenCapture {
    pub(super) fn is_secure_desktop_active(&self) -> bool {
        is_secure_desktop_active()
    }
    pub(super) fn try_new() -> Option<Self> {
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

    pub(super) fn capture_edges_and_glow(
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

