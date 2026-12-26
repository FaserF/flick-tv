//! WinRT `UISettings` (accent color, theme, animations, transparency) & Windows Hello
//! (`UserConsentVerifier`) verification bridge.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize)]
pub struct WinRtUiSettings {
    pub supported: bool,
    pub accent_hex: String,
    pub is_dark_mode: bool,
    pub animations_enabled: bool,
    pub advanced_effects_enabled: bool,
}

#[derive(Debug, Clone, Deserialize)]
pub struct WindowsHelloRequest {
    #[serde(default = "default_reason")]
    pub message: String,
}

fn default_reason() -> String {
    "Confirm this action with Windows Hello".to_string()
}

#[derive(Debug, Clone, Serialize)]
pub struct WindowsHelloResponse {
    pub verified: bool,
    pub status: String,
}

#[cfg(target_os = "windows")]
pub fn read_ui_settings() -> WinRtUiSettings {
    use windows::UI::ViewManagement::{UIColorType, UISettings};

    let Ok(settings) = UISettings::new() else {
        return WinRtUiSettings {
            supported: false,
            accent_hex: "#38BDF8".to_string(),
            is_dark_mode: true,
            animations_enabled: true,
            advanced_effects_enabled: true,
        };
    };

    let accent_hex = settings
        .GetColorValue(UIColorType::Accent)
        .map(|c| format!("#{:02X}{:02X}{:02X}", c.R, c.G, c.B))
        .unwrap_or_else(|_| "#38BDF8".to_string());
    let is_dark_mode = settings
        .GetColorValue(UIColorType::Background)
        .map(|c| (u16::from(c.R) + u16::from(c.G) + u16::from(c.B)) < 384)
        .unwrap_or(true);
    let animations_enabled = settings.AnimationsEnabled().unwrap_or(true);
    let advanced_effects_enabled = settings.AdvancedEffectsEnabled().unwrap_or(true);

    WinRtUiSettings {
        supported: true,
        accent_hex,
        is_dark_mode,
        animations_enabled,
        advanced_effects_enabled,
    }
}

#[cfg(not(target_os = "windows"))]
pub fn read_ui_settings() -> WinRtUiSettings {
    WinRtUiSettings {
        supported: false,
        accent_hex: "#38BDF8".to_string(),
        is_dark_mode: true,
        animations_enabled: true,
        advanced_effects_enabled: true,
    }
}

#[cfg(target_os = "windows")]
pub fn verify_windows_hello(message: &str) -> WindowsHelloResponse {
    use windows::Security::Credentials::UI::{
        UserConsentVerificationResult, UserConsentVerifier,
    };
    use windows::core::HSTRING;

    let status = (|| -> anyhow::Result<UserConsentVerificationResult> {
        let op = UserConsentVerifier::RequestVerificationAsync(&HSTRING::from(message))?;
        Ok(op.join()?)
    })();

    match status {
        Ok(UserConsentVerificationResult::Verified) => WindowsHelloResponse {
            verified: true,
            status: "verified".to_string(),
        },
        Ok(UserConsentVerificationResult::DeviceNotPresent) => WindowsHelloResponse {
            verified: false,
            status: "device_not_present".to_string(),
        },
        Ok(UserConsentVerificationResult::NotConfiguredForUser) => WindowsHelloResponse {
            verified: false,
            status: "not_configured".to_string(),
        },
        Ok(UserConsentVerificationResult::Canceled) => WindowsHelloResponse {
            verified: false,
            status: "canceled".to_string(),
        },
        Ok(UserConsentVerificationResult::RetriesExhausted) => WindowsHelloResponse {
            verified: false,
            status: "retries_exhausted".to_string(),
        },
        Ok(_) => WindowsHelloResponse {
            verified: false,
            status: "denied".to_string(),
        },
        Err(_) => WindowsHelloResponse {
            verified: false,
            status: "error".to_string(),
        },
    }
}

#[cfg(not(target_os = "windows"))]
pub fn verify_windows_hello(_message: &str) -> WindowsHelloResponse {
    WindowsHelloResponse {
        verified: false,
        status: "unsupported_os".to_string(),
    }
}
