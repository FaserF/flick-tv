//! Native WinRT System Media Transport Controls (SMTC) publisher & hardware media key bridge.
//!
//! Gated under `#[cfg(target_os = "windows")]` with clean non-Windows stubs for cross-platform checks.

use serde::{Deserialize, Serialize};
use tokio::sync::broadcast;

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct SmtcUpdateRequest {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub artist: String,
    #[serde(default)]
    pub album: String,
    /// `playing`, `paused`, `stopped`, or `closed`
    #[serde(default = "default_status")]
    pub status: String,
    #[serde(default)]
    pub thumbnail_url: Option<String>,
    #[serde(default)]
    pub position_ms: u64,
    #[serde(default)]
    pub duration_ms: u64,
}

fn default_status() -> String {
    "stopped".to_string()
}

#[derive(Debug, Clone, Serialize)]
pub struct SmtcEvent {
    pub kind: String,
    pub command: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub position_ms: Option<u64>,
}

/// Applies metadata, artwork & playback status to Windows SMTC (lockscreen + volume flyout).
#[cfg(target_os = "windows")]
pub fn update_smtc(
    req: &SmtcUpdateRequest,
    event_tx: &broadcast::Sender<serde_json::Value>,
) -> anyhow::Result<bool> {
    use std::sync::{Mutex, OnceLock};
    use windows::Foundation::TypedEventHandler;
    use windows::Media::Control::GlobalSystemMediaTransportControlsSessionManager;
    use windows::Media::Playback::MediaPlayer;
    use windows::Media::{
        MediaPlaybackStatus, MediaPlaybackType, SystemMediaTransportControls,
        SystemMediaTransportControlsButton, SystemMediaTransportControlsButtonPressedEventArgs,
    };
    use windows::core::HSTRING;

    struct HeldPlayer(MediaPlayer);
    // SAFETY: WinRT MediaPlayer is agile and guarded behind a Mutex.
    unsafe impl Send for HeldPlayer {}

    static PLAYER: OnceLock<Mutex<Option<HeldPlayer>>> = OnceLock::new();
    let _ = GlobalSystemMediaTransportControlsSessionManager::RequestAsync();

    let status = match req.status.trim().to_ascii_lowercase().as_str() {
        "playing" => MediaPlaybackStatus::Playing,
        "paused" => MediaPlaybackStatus::Paused,
        "closed" => MediaPlaybackStatus::Closed,
        _ => MediaPlaybackStatus::Stopped,
    };

    let guard_mutex = PLAYER.get_or_init(|| Mutex::new(None));
    let mut guard = guard_mutex.lock().map_err(|_| anyhow::anyhow!("SMTC lock poisoned"))?;
    let is_new = guard.is_none();
    if is_new {
        *guard = Some(HeldPlayer(MediaPlayer::new()?));
    }
    let player = &guard.as_ref().expect("player initialized").0;
    let smtc = player.SystemMediaTransportControls()?;
    smtc.SetIsEnabled(status != MediaPlaybackStatus::Closed)?;
    smtc.SetIsPlayEnabled(true)?;
    smtc.SetIsPauseEnabled(true)?;
    smtc.SetIsNextEnabled(true)?;
    smtc.SetIsPreviousEnabled(true)?;
    smtc.SetIsStopEnabled(true)?;
    smtc.SetPlaybackStatus(status)?;

    let updater = smtc.DisplayUpdater()?;
    updater.SetType(MediaPlaybackType::Music)?;
    let music = updater.MusicProperties()?;
    music.SetTitle(&HSTRING::from(req.title.as_str()))?;
    music.SetArtist(&HSTRING::from(req.artist.as_str()))?;
    music.SetAlbumTitle(&HSTRING::from(req.album.as_str()))?;
    updater.Update()?;

    if is_new {
        let tx = event_tx.clone();
        let _ = smtc.ButtonPressed(&TypedEventHandler::<
            SystemMediaTransportControls,
            SystemMediaTransportControlsButtonPressedEventArgs,
        >::new(move |_sender, args| {
            if let Some(a) = args.as_ref()
                && let Ok(btn) = a.Button()
            {
                let cmd = match btn {
                    SystemMediaTransportControlsButton::Play => "play",
                    SystemMediaTransportControlsButton::Pause => "pause",
                    SystemMediaTransportControlsButton::Stop => "stop",
                    SystemMediaTransportControlsButton::Next => "next",
                    SystemMediaTransportControlsButton::Previous => "previous",
                    _ => return Ok(()),
                };
                let _ = tx.send(serde_json::json!({
                    "type": "winrt.smtc_command",
                    "command": cmd,
                }));
            }
            Ok(())
        }));
    }

    Ok(true)
}

#[cfg(not(target_os = "windows"))]
pub fn update_smtc(
    _req: &SmtcUpdateRequest,
    _event_tx: &broadcast::Sender<serde_json::Value>,
) -> anyhow::Result<bool> {
    Ok(false)
}
