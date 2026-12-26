use super::*;

/// Detect whether Windows has switched to the Secure Desktop (UAC prompt / Lock Screen).
pub(super) fn is_secure_desktop_active() -> bool {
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

pub(super) fn post_process_sampled_leds(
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

