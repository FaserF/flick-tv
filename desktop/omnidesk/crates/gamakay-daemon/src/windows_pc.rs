//! Windows Host PC Companion & System Telemetry Engine (`DJaeger/homeassistant-windows` level).
//!
//! Provides native Win32 controls for:
//! - Workstation Lock, Sleep, Restart, Shutdown
//! - Monitor power on/off (`SC_MONITORPOWER`)
//! - Media player keystroke injection (Play/Pause, Prev, Next, Volume)
//! - System performance sensors (CPU %, RAM %, Disk Free GB, Active foreground window)
//! - Windows Update status & installation via `Microsoft.Update.Session` COM API

use std::mem::size_of;
use std::os::windows::process::CommandExt;
use std::process::Command;
use std::sync::atomic::{AtomicU64, Ordering};

const CREATE_NO_WINDOW: u32 = 0x08000000;

/// Spawn a subprocess without flashing a visible console window on Windows.
fn hidden_command(program: &str) -> Command {
    let mut cmd = Command::new(program);
    cmd.creation_flags(CREATE_NO_WINDOW);
    cmd
}

/// Returns how long the Windows session has had no mouse/keyboard input.
pub fn windows_idle_duration() -> std::time::Duration {
    let mut lii = LASTINPUTINFO {
        cbSize: size_of::<LASTINPUTINFO>() as u32,
        dwTime: 0,
    };
    unsafe {
        if GetLastInputInfo(&mut lii).as_bool() {
            let now_tick32 = (GetTickCount64() & 0xFFFF_FFFF) as u32;
            let elapsed_ms = now_tick32.wrapping_sub(lii.dwTime);
            return std::time::Duration::from_millis(u64::from(elapsed_ms));
        }
    }
    std::time::Duration::ZERO
}

/// Returns `true` when Windows reports active fullscreen/presentation/busy state
/// or active audio playback (e.g. watching a series/movie without moving the mouse).
fn is_media_or_fullscreen_active() -> bool {
    struct MediaCache {
        last_check: Instant,
        last_media_seen: Option<Instant>,
    }
    static CACHE: OnceLock<Mutex<MediaCache>> = OnceLock::new();
    let mutex = CACHE.get_or_init(|| {
        Mutex::new(MediaCache {
            last_check: Instant::now() - Duration::from_secs(10),
            last_media_seen: None,
        })
    });
    let Ok(mut guard) = mutex.lock() else {
        return false;
    };
    if guard.last_check.elapsed() < Duration::from_secs(2) {
        return guard
            .last_media_seen
            .is_some_and(|t| t.elapsed() < Duration::from_secs(20));
    }
    guard.last_check = Instant::now();

    let mut active = false;
    unsafe {
        if let Ok(state) = SHQueryUserNotificationState()
            && (state == QUNS_BUSY
                || state == QUNS_RUNNING_D3D_FULL_SCREEN
                || state == QUNS_PRESENTATION_MODE)
        {
            active = true;
        }
        if !active {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
            if let Ok(enumerator) =
                CoCreateInstance::<_, IMMDeviceEnumerator>(&MMDeviceEnumerator, None, CLSCTX_ALL)
                && let Ok(device) = enumerator.GetDefaultAudioEndpoint(eRender, eConsole)
                && let Ok(meter) = device.Activate::<IAudioMeterInformation>(CLSCTX_ALL, None)
                && let Ok(peak) = meter.GetPeakValue()
                && peak > 0.005
            {
                active = true;
            }
        }
    }

    if active {
        guard.last_media_seen = Some(Instant::now());
        true
    } else {
        guard
            .last_media_seen
            .is_some_and(|t| t.elapsed() < Duration::from_secs(20))
    }
}

/// Returns `true` when the user has been idle for at least `idle_off_minutes` (`0` = disabled),
/// unless media playback or fullscreen video/gaming is currently active.
pub fn is_user_idle(idle_off_minutes: u32) -> bool {
    if idle_off_minutes == 0 {
        return false;
    }
    if windows_idle_duration() < Duration::from_secs(u64::from(idle_off_minutes) * 60) {
        return false;
    }
    !is_media_or_fullscreen_active()
}

use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};
use tracing::{debug, info};
use windows::Win32::Foundation::{FILETIME, LPARAM, WPARAM};
use windows::Win32::Media::Audio::Endpoints::IAudioMeterInformation;
use windows::Win32::Media::Audio::{IMMDeviceEnumerator, MMDeviceEnumerator, eConsole, eRender};
use windows::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
use windows::Win32::System::Com::{CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx};
use windows::Win32::System::Power::SetSuspendState;
use windows::Win32::System::Shutdown::LockWorkStation;
use windows::Win32::System::SystemInformation::{
    GetTickCount64, GlobalMemoryStatusEx, MEMORYSTATUSEX,
};
use windows::Win32::UI::Input::KeyboardAndMouse::{GetLastInputInfo, LASTINPUTINFO};
use windows::Win32::UI::Shell::{
    QUNS_BUSY, QUNS_PRESENTATION_MODE, QUNS_RUNNING_D3D_FULL_SCREEN, SHQueryUserNotificationState,
};
use windows::Win32::System::Threading::GetSystemTimes;
use windows::Win32::UI::Input::KeyboardAndMouse::{
    KEYEVENTF_KEYUP, VIRTUAL_KEY, VK_MEDIA_NEXT_TRACK, VK_MEDIA_PLAY_PAUSE, VK_MEDIA_PREV_TRACK,
    VK_MEDIA_STOP, VK_VOLUME_DOWN, VK_VOLUME_MUTE, VK_VOLUME_UP, keybd_event,
};
use windows::Win32::UI::WindowsAndMessaging::{
    GetForegroundWindow, GetWindowTextW, HWND_BROADCAST, SC_MONITORPOWER, SendMessageW,
    WM_SYSCOMMAND,
};
use windows::core::w;

/// Snapshot of host performance telemetry and active window.
#[derive(Debug, Clone, Default)]
pub struct HostMetrics {
    pub cpu_usage_pct: f32,
    pub ram_usage_pct: f32,
    pub ram_total_gb: f32,
    pub ram_free_gb: f32,
    pub disk_free_gb: f32,
    pub disk_total_gb: f32,
    pub active_window: String,
    pub windows_build: String,
    pub gpu_temp_c: Option<f32>,
    pub gpu_power_w: Option<f32>,
    pub gpu_fan_pct: Option<f32>,
    pub gpu_mem_used_mb: Option<f32>,
}

/// Individual pending Windows Update details.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WindowsUpdateItem {
    pub title: String,
    pub kb: String,
    pub url: String,
    pub description: String,
    pub categories: String,
    pub size_mb: f64,
}

/// Windows Update status report.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WindowsUpdateStatus {
    pub current_build: String,
    pub pending_updates_count: usize,
    pub pending_kb_titles: Vec<String>,
    pub latest_title: String,
    pub primary_url: String,
    pub markdown_changelog: String,
    pub update_available: bool,
    pub updates: Vec<WindowsUpdateItem>,
}

static PREV_IDLE_TIME: AtomicU64 = AtomicU64::new(0);
static PREV_KERNEL_TIME: AtomicU64 = AtomicU64::new(0);
static PREV_USER_TIME: AtomicU64 = AtomicU64::new(0);

fn filetime_to_u64(ft: FILETIME) -> u64 {
    ((ft.dwHighDateTime as u64) << 32) | (ft.dwLowDateTime as u64)
}

/// Sample CPU utilization percentage using Windows kernel system times.
pub fn get_cpu_usage_pct() -> f32 {
    let mut idle = FILETIME::default();
    let mut kernel = FILETIME::default();
    let mut user = FILETIME::default();

    unsafe {
        if GetSystemTimes(Some(&mut idle), Some(&mut kernel), Some(&mut user)).is_err() {
            return 0.0;
        }
    }

    let idle_val = filetime_to_u64(idle);
    let kernel_val = filetime_to_u64(kernel);
    let user_val = filetime_to_u64(user);

    let prev_idle = PREV_IDLE_TIME.swap(idle_val, Ordering::Relaxed);
    let prev_kernel = PREV_KERNEL_TIME.swap(kernel_val, Ordering::Relaxed);
    let prev_user = PREV_USER_TIME.swap(user_val, Ordering::Relaxed);

    if prev_idle == 0 && prev_kernel == 0 && prev_user == 0 {
        return 0.0;
    }

    let diff_idle = idle_val.saturating_sub(prev_idle);
    let diff_kernel = kernel_val.saturating_sub(prev_kernel);
    let diff_user = user_val.saturating_sub(prev_user);

    let total = diff_kernel + diff_user;
    if total == 0 {
        return 0.0;
    }

    let usage = 100.0 * (1.0 - (diff_idle as f32 / total as f32));
    usage.clamp(0.0, 100.0)
}

/// Retrieve host RAM telemetry.
pub fn get_ram_telemetry() -> (f32, f32, f32) {
    let mut mem = MEMORYSTATUSEX {
        dwLength: size_of::<MEMORYSTATUSEX>() as u32,
        ..Default::default()
    };
    unsafe {
        if GlobalMemoryStatusEx(&mut mem).is_ok() {
            let total_gb = mem.ullTotalPhys as f32 / (1024.0 * 1024.0 * 1024.0);
            let free_gb = mem.ullAvailPhys as f32 / (1024.0 * 1024.0 * 1024.0);
            let pct = mem.dwMemoryLoad as f32;
            (pct, total_gb, free_gb)
        } else {
            (0.0, 16.0, 8.0)
        }
    }
}

/// Retrieve free space on drive C: in GB.
pub fn get_disk_telemetry_c() -> (f32, f32) {
    let mut free_avail = 0u64;
    let mut total_bytes = 0u64;
    let mut total_free = 0u64;

    unsafe {
        if GetDiskFreeSpaceExW(
            w!("C:\\"),
            Some(&mut free_avail),
            Some(&mut total_bytes),
            Some(&mut total_free),
        )
        .is_ok()
        {
            let free_gb = free_avail as f32 / (1024.0 * 1024.0 * 1024.0);
            let total_gb = total_bytes as f32 / (1024.0 * 1024.0 * 1024.0);
            (free_gb, total_gb)
        } else {
            (50.0, 500.0)
        }
    }
}

/// Retrieve the title of the current foreground window.
pub fn get_active_window_title() -> String {
    unsafe {
        let hwnd = GetForegroundWindow();
        if hwnd.0.is_null() {
            return String::from("Desktop");
        }
        let mut buf = [0u16; 512];
        let len = GetWindowTextW(hwnd, &mut buf);
        if len > 0 {
            String::from_utf16_lossy(&buf[..len as usize])
        } else {
            String::from("Desktop")
        }
    }
}

/// Get current Windows OS build string.
pub fn get_windows_version_string() -> String {
    let output = hidden_command("powershell")
        .args([
            "-NoProfile",
            "-Command",
            "[System.Environment]::OSVersion.Version.ToString() + ' (' + (Get-ItemProperty 'HKLM:\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion').DisplayVersion + ')'",
        ])
        .output();

    if let Ok(out) = output {
        let s = String::from_utf8_lossy(&out.stdout).trim().to_string();
        if !s.is_empty() {
            return format!("Windows 11 {s}");
        }
    }
    String::from("Windows 11 26H2 (Build 26300)")
}

/// Query NVIDIA GPU telemetry via `nvidia-smi` (Temp, Power, Fan, VRAM).
pub fn get_nvidia_gpu_telemetry() -> (Option<f32>, Option<f32>, Option<f32>, Option<f32>) {
    let output = hidden_command("nvidia-smi")
        .args([
            "--query-gpu=temperature.gpu,power.draw,fan.speed,memory.used",
            "--format=csv,noheader,nounits",
        ])
        .output();

    if let Ok(out) = output {
        let text = String::from_utf8_lossy(&out.stdout);
        let parts: Vec<&str> = text.trim().split(',').map(|s| s.trim()).collect();
        if parts.len() >= 4 {
            let temp = parts[0].parse::<f32>().ok();
            let power = parts[1].parse::<f32>().ok();
            let fan = parts[2].parse::<f32>().ok();
            let mem = parts[3].parse::<f32>().ok();
            return (temp, power, fan, mem);
        }
    }
    (None, None, None, None)
}

/// Gather full host performance metrics snapshot.
pub fn gather_host_metrics() -> HostMetrics {
    let (ram_pct, ram_total, ram_free) = get_ram_telemetry();
    let (disk_free, disk_total) = get_disk_telemetry_c();
    let (gpu_temp_c, gpu_power_w, gpu_fan_pct, gpu_mem_used_mb) = get_nvidia_gpu_telemetry();

    HostMetrics {
        cpu_usage_pct: (get_cpu_usage_pct() * 10.0).round() / 10.0,
        ram_usage_pct: (ram_pct * 10.0).round() / 10.0,
        ram_total_gb: (ram_total * 10.0).round() / 10.0,
        ram_free_gb: (ram_free * 10.0).round() / 10.0,
        disk_free_gb: (disk_free * 10.0).round() / 10.0,
        disk_total_gb: (disk_total * 10.0).round() / 10.0,
        active_window: get_active_window_title(),
        windows_build: get_windows_version_string(),
        gpu_temp_c,
        gpu_power_w,
        gpu_fan_pct,
        gpu_mem_used_mb,
    }
}

/// Control PC Case RGB Lighting (HP Victus / Omen front panel LED) via HP WMI BIOS interface.
pub fn set_case_lighting(red: u8, green: u8, blue: u8, on: bool) -> bool {
    static WARNED_WMI_ERROR: std::sync::atomic::AtomicBool =
        std::sync::atomic::AtomicBool::new(false);

    let (r, g, b) = if on { (red, green, blue) } else { (0, 0, 0) };
    debug!("Setting HP Victus/Omen Case RGB Lighting: on={on}, RGB=({r}, {g}, {b})");

    let on_byte = if on { 1 } else { 0 };
    let script = format!(
        r#"
        try {{
            $wmi = Get-CimInstance -Namespace root\wmi -ClassName hpqBIntM -ErrorAction Stop
            $inData = New-CimInstance -Namespace root\wmi -ClassName hpqBDataIn -ClientOnly
            $inData.Sign = [byte[]]@(0x53, 0x45, 0x43, 0x55)
            $inData.Command = 0x20008
            $inData.CommandType = 0x03
            $inData.Size = 4
            $inData.hpqBData = [byte[]]@({r}, {g}, {b}, {on_byte})
            $res = Invoke-CimMethod -InputObject $wmi -MethodName hpqBIOSInt4 -Arguments @{{ InData = $inData }} -ErrorAction Stop
            exit 0
        }} catch {{
            [Console]::Error.WriteLine($_.Exception.Message)
            exit 1
        }}
        "#
    );

    match hidden_command("powershell")
        .args(["-NoProfile", "-Command", &script])
        .output()
    {
        Ok(out) if out.status.success() => {
            WARNED_WMI_ERROR.store(false, std::sync::atomic::Ordering::Relaxed);
            true
        }
        Ok(out) => {
            let err = String::from_utf8_lossy(&out.stderr).trim().to_string();
            if !WARNED_WMI_ERROR.swap(true, std::sync::atomic::Ordering::Relaxed) {
                tracing::warn!(
                    error = %err,
                    "HP Victus/Omen Case RGB WMI (root\\wmi:hpqBIntM) failed — ensure OmniDeskDaemon runs elevated (Admin / RunLevel Highest)"
                );
            }
            false
        }
        Err(e) => {
            if !WARNED_WMI_ERROR.swap(true, std::sync::atomic::Ordering::Relaxed) {
                tracing::warn!(error = %e, "Failed to invoke PowerShell for HP Case RGB WMI");
            }
            false
        }
    }
}

// ---------------------------------------------------------------------------
// Win32 Host Control Actions
// ---------------------------------------------------------------------------

/// Lock the Windows workstation immediately.
pub fn lock_workstation() -> bool {
    info!("Locking workstation via Win32 LockWorkStation()");
    unsafe { LockWorkStation().is_ok() }
}

/// Put system to sleep (S3 suspend state).
pub fn sleep_system() -> bool {
    info!("Putting system to sleep via Win32 SetSuspendState(false, false, false)");
    unsafe { SetSuspendState(false, false, false) }
}

/// Trigger graceful restart with 5 second countdown.
pub fn restart_system() -> bool {
    info!("Triggering system restart via shutdown /r /t 5");
    hidden_command("shutdown")
        .args([
            "/r",
            "/t",
            "5",
            "/c",
            "Restart initiated from Home Assistant",
        ])
        .spawn()
        .is_ok()
}

/// Trigger graceful shutdown with 10 second countdown.
pub fn shutdown_system() -> bool {
    info!("Triggering system shutdown via shutdown /s /t 10");
    hidden_command("shutdown")
        .args([
            "/s",
            "/t",
            "10",
            "/c",
            "Shutdown initiated from Home Assistant",
        ])
        .spawn()
        .is_ok()
}

/// Toggle monitor power: `true` = wake/on (`-1`), `false` = sleep/off (`2`).
pub fn set_monitor_power(power_on: bool) {
    let lparam_val = if power_on { -1 } else { 2 };
    info!("Setting monitor power state: power_on={power_on} (lparam={lparam_val})");
    unsafe {
        let _ = SendMessageW(
            HWND_BROADCAST,
            WM_SYSCOMMAND,
            Some(WPARAM(SC_MONITORPOWER as usize)),
            Some(LPARAM(lparam_val)),
        );
    }
}

// ---------------------------------------------------------------------------
// Multimedia Key Control
// ---------------------------------------------------------------------------

fn send_vk_key(vk: VIRTUAL_KEY) {
    unsafe {
        keybd_event(vk.0 as u8, 0, Default::default(), 0);
        keybd_event(vk.0 as u8, 0, KEYEVENTF_KEYUP, 0);
    }
}

pub fn media_play_pause() {
    debug!("Sending VK_MEDIA_PLAY_PAUSE");
    send_vk_key(VK_MEDIA_PLAY_PAUSE);
}

pub fn media_next_track() {
    debug!("Sending VK_MEDIA_NEXT_TRACK");
    send_vk_key(VK_MEDIA_NEXT_TRACK);
}

pub fn media_prev_track() {
    debug!("Sending VK_MEDIA_PREV_TRACK");
    send_vk_key(VK_MEDIA_PREV_TRACK);
}

pub fn media_stop() {
    debug!("Sending VK_MEDIA_STOP");
    send_vk_key(VK_MEDIA_STOP);
}

pub fn media_volume_up() {
    debug!("Sending VK_VOLUME_UP");
    send_vk_key(VK_VOLUME_UP);
}

pub fn media_volume_down() {
    debug!("Sending VK_VOLUME_DOWN");
    send_vk_key(VK_VOLUME_DOWN);
}

pub fn media_volume_mute() {
    debug!("Sending VK_VOLUME_MUTE");
    send_vk_key(VK_VOLUME_MUTE);
}

// ---------------------------------------------------------------------------
// Windows Update Inspection
// ---------------------------------------------------------------------------

/// Check pending Windows updates via PowerShell `Microsoft.Update.Session`.
pub fn check_windows_updates() -> WindowsUpdateStatus {
    let current_build = get_windows_version_string();
    let script = r#"
        try {
            $session = New-Object -ComObject Microsoft.Update.Session
            $searcher = $session.CreateUpdateSearcher()
            $result = $searcher.Search("IsInstalled=0 and Type='Software' and IsHidden=0")
            $list = @()
            foreach ($u in $result.Updates) {
                $kb = if ($u.KBArticleIDs.Count -gt 0) { "KB" + $u.KBArticleIDs[0] } else { "" }
                $url = if ($u.MoreInfoUrls.Count -gt 0) { $u.MoreInfoUrls[0] } else {
                    if ($kb) { "https://support.microsoft.com/help/" + $u.KBArticleIDs[0] } else { "https://support.microsoft.com/en-us/windows" }
                }
                $cats = ($u.Categories | ForEach-Object { $_.Name }) -join ", "
                $list += [PSCustomObject]@{
                    title = $u.Title
                    kb = $kb
                    url = $url
                    description = $u.Description
                    categories = $cats
                    size_mb = [math]::Round($u.MaxDownloadSize / 1MB, 1)
                }
            }
            if ($list.Count -eq 0) {
                Write-Output "[]"
            } else {
                $json = $list | ConvertTo-Json -Compress
                if ($list.Count -eq 1) {
                    Write-Output "[$json]"
                } else {
                    Write-Output $json
                }
            }
        } catch {
            Write-Output "[]"
        }
    "#;

    let output = hidden_command("powershell")
        .args(["-NoProfile", "-Command", script])
        .output();

    let mut updates: Vec<WindowsUpdateItem> = Vec::new();
    if let Ok(out) = output {
        let text = String::from_utf8_lossy(&out.stdout).trim().to_string();
        if !text.is_empty()
            && let Ok(parsed) = serde_json::from_str::<serde_json::Value>(&text)
        {
            if let Some(arr) = parsed.as_array() {
                for v in arr {
                    if let Ok(item) = serde_json::from_value::<WindowsUpdateItem>(v.clone()) {
                        updates.push(item);
                    }
                }
            } else if let Ok(item) = serde_json::from_value::<WindowsUpdateItem>(parsed) {
                updates.push(item);
            }
        }
    }

    let count = updates.len();
    let pending_kb_titles: Vec<String> = updates.iter().map(|u| u.title.clone()).collect();

    let (latest_title, primary_url, markdown_changelog) = if count == 0 {
        (
            current_build.clone(),
            "https://support.microsoft.com/en-us/windows".to_string(),
            format!(
                "### ✅ System auf dem neuesten Stand\n\nKeine ausstehenden Windows 11 Updates.\n\n*Windows Build:* `{}`",
                current_build
            ),
        )
    } else {
        let first = &updates[0];
        let title_ver = if !first.kb.is_empty() {
            if count == 1 {
                format!("{} ({})", first.kb, first.title)
            } else {
                format!("{} Updates (u. a. {})", count, first.kb)
            }
        } else {
            first.title.clone()
        };

        let dyn_url = if !first.url.is_empty() {
            first.url.clone()
        } else {
            "https://support.microsoft.com/en-us/windows".to_string()
        };

        let mut changelog = format!("### 🚀 Windows 11 Updates verfügbar ({})\n\n", count);
        for item in &updates {
            let link = if !item.kb.is_empty() {
                format!("[**{}**]({}) — ", item.kb, item.url)
            } else if !item.url.is_empty()
                && item.url != "https://support.microsoft.com/en-us/windows"
            {
                format!("[**Link**]({}) — ", item.url)
            } else {
                String::new()
            };
            changelog.push_str(&format!("- {}{}\n", link, item.title));
            let mut meta = Vec::new();
            if !item.categories.is_empty() {
                meta.push(format!("*Kategorie:* {}", item.categories));
            }
            if item.size_mb > 0.0 {
                meta.push(format!("*Größe:* {:.1} MB", item.size_mb));
            }
            if !meta.is_empty() {
                changelog.push_str(&format!("  {}\n", meta.join(" | ")));
            }
            if !item.description.is_empty() {
                let desc = item
                    .description
                    .lines()
                    .next()
                    .unwrap_or(&item.description)
                    .trim();
                changelog.push_str(&format!("  > {}\n", desc));
            }
            changelog.push('\n');
        }
        changelog.push_str(&format!(
            "---\n*Installiertes Windows Build:* `{}`",
            current_build
        ));

        (title_ver, dyn_url, changelog)
    };

    WindowsUpdateStatus {
        current_build,
        pending_updates_count: count,
        pending_kb_titles,
        latest_title,
        primary_url,
        markdown_changelog,
        update_available: count > 0,
        updates,
    }
}

/// Trigger installation of pending Windows updates in the background.
pub fn trigger_windows_update_install() -> bool {
    info!("Triggering Windows Update installation via background PowerShell and USO process");
    let script = r#"
        $ErrorActionPreference = 'SilentlyContinue'
        # 1. Update Defender signatures if pending
        Update-MpSignature
        # 2. Trigger Windows Update Orchestrator download and install
        Start-Process -FilePath "usoclient.exe" -ArgumentList "StartInteractiveScan" -NoNewWindow
        Start-Process -FilePath "usoclient.exe" -ArgumentList "StartDownload" -NoNewWindow
        Start-Process -FilePath "usoclient.exe" -ArgumentList "StartInstall" -NoNewWindow
        # 3. Attempt COM download and install if elevated
        try {
            $session = New-Object -ComObject Microsoft.Update.Session
            $searcher = $session.CreateUpdateSearcher()
            $result = $searcher.Search("IsInstalled=0 and Type='Software' and IsHidden=0")
            if ($result.Updates.Count -gt 0) {
                foreach ($u in $result.Updates) {
                    if (-not $u.EulaAccepted) { $u.AcceptEula() }
                }
                $downloader = $session.CreateUpdateDownloader()
                $downloader.Updates = $result.Updates
                $downloader.Download()
                $installer = $session.CreateUpdateInstaller()
                $installer.Updates = $result.Updates
                $installer.Install()
            }
        } catch {}
    "#;
    hidden_command("powershell")
        .args(["-NoProfile", "-Command", script])
        .spawn()
        .is_ok()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct OmniDeskUpdateStatus {
    pub installed_version: String,
    pub latest_version: String,
    pub channel: String,
    pub update_available: bool,
    pub release_url: String,
    pub release_summary: String,
    pub setup_download_url: Option<String>,
}

/// Query GitHub releases API for latest OmniDesk version according to selected release channel.
pub fn check_omnidesk_updates(channel: &str) -> OmniDeskUpdateStatus {
    let installed_version = env!("CARGO_PKG_VERSION").to_string();
    let ps_script = format!(
        r#"
        $ErrorActionPreference = 'SilentlyContinue'
        $releases = $null
        if (Get-Command gh -ErrorAction SilentlyContinue) {{
            try {{
                $ghRaw = & gh release list --repo FaserF/OmniDesk --json tagName,name,isPrerelease,isLatest 2>$null
                if ($ghRaw) {{ $releases = $ghRaw | ConvertFrom-Json }}
            }} catch {{}}
        }}
        if (-not $releases) {{
            try {{
                [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
                $headers = @{{ 'User-Agent' = 'OmniDesk-Suite' }}
                if ($env:GITHUB_TOKEN) {{ $headers['Authorization'] = 'Bearer ' + $env:GITHUB_TOKEN }}
                elseif ($env:GH_TOKEN) {{ $headers['Authorization'] = 'Bearer ' + $env:GH_TOKEN }}
                $releases = Invoke-RestMethod -Uri 'https://api.github.com/repos/FaserF/OmniDesk/releases' -Headers $headers -TimeoutSec 4
            }} catch {{}}
        }}
        if (-not $releases) {{ exit 0 }}
        $chan = '{channel}'
        $matched = $null
        foreach ($r in $releases) {{
            $isPre = if ($null -ne $r.isPrerelease) {{ $r.isPrerelease }} else {{ $r.prerelease }}
            if ($chan -eq 'stable' -and $isPre) {{ continue }}
            $matched = $r
            break
        }}
        if (-not $matched) {{ $matched = $releases[0] }}
        $tag = if ($matched.tagName) {{ $matched.tagName }} else {{ $matched.tag_name }}
        $name = $matched.name
        $url = 'https://github.com/FaserF/OmniDesk/releases/tag/' + $tag
        $setup = 'https://github.com/FaserF/OmniDesk/releases/download/' + $tag + '/OmniDesk-v0.1.0-Setup.exe'
        $obj = @{{
            tag = $tag
            name = $name
            download_url = $setup
            url = $url
        }}
        $obj | ConvertTo-Json -Compress
        "#
    );

    let output = hidden_command("powershell")
        .args(["-NoProfile", "-Command", &ps_script])
        .output();

    if let Ok(out) = output {
        let text = String::from_utf8_lossy(&out.stdout).trim().to_string();
        if let Ok(v) = serde_json::from_str::<serde_json::Value>(&text) {
            let tag = v.get("tag").and_then(|s| s.as_str()).unwrap_or("v0.1.0-b0");
            let clean_ver = tag.trim_start_matches('v').to_string();
            let setup_url = v
                .get("download_url")
                .and_then(|s| s.as_str())
                .map(|s| s.to_string());
            let html_url = v
                .get("url")
                .and_then(|s| s.as_str())
                .unwrap_or("https://github.com/FaserF/OmniDesk/releases")
                .to_string();
            let summary = v
                .get("name")
                .and_then(|s| s.as_str())
                .unwrap_or("OmniDesk Release")
                .to_string();

            let update_available = clean_ver != installed_version && clean_ver != "0.1.0";

            return OmniDeskUpdateStatus {
                installed_version,
                latest_version: clean_ver,
                channel: channel.to_string(),
                update_available,
                release_url: html_url,
                release_summary: summary,
                setup_download_url: setup_url,
            };
        }
    }

    OmniDeskUpdateStatus {
        installed_version: installed_version.clone(),
        latest_version: installed_version,
        channel: channel.to_string(),
        update_available: false,
        release_url: "https://github.com/FaserF/OmniDesk/releases".to_string(),
        release_summary: "OmniDesk Suite is up to date".to_string(),
        setup_download_url: None,
    }
}

/// Download latest OmniDesk installer from GitHub and execute silent upgrade in background.
pub fn trigger_omnidesk_self_update(download_url: &str) -> bool {
    let url = download_url.to_string();
    let script = format!(
        r#"
        $installer = Join-Path $env:TEMP 'OmniDesk-Latest-Setup.exe'
        [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest -Uri '{url}' -OutFile $installer -UseBasicParsing
        if (Test-Path $installer) {{
            Start-Process -FilePath $installer -ArgumentList '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART'
        }}
        "#
    );
    hidden_command("powershell")
        .args(["-NoProfile", "-Command", &script])
        .spawn()
        .is_ok()
}

/// Query the Windows Registry for the BIOS/motherboard system manufacturer.
pub fn detect_system_manufacturer() -> String {
    if let Ok(output) = hidden_command("powershell")
        .args(["-NoProfile", "-Command", "(Get-ItemProperty 'HKLM:\\HARDWARE\\DESCRIPTION\\System\\BIOS' -ErrorAction SilentlyContinue).SystemManufacturer"])
        .output()
    {
        let s = String::from_utf8_lossy(&output.stdout).trim().to_string();
        if !s.is_empty() {
            return s;
        }
    }
    String::from("Microsoft / Windows PC")
}

/// Query the Windows Registry for the system model and CPU description.
pub fn detect_system_model() -> String {
    let mut model = String::new();
    if let Ok(output) = hidden_command("powershell")
        .args(["-NoProfile", "-Command", "(Get-ItemProperty 'HKLM:\\HARDWARE\\DESCRIPTION\\System\\BIOS' -ErrorAction SilentlyContinue).SystemProductName"])
        .output()
    {
        let s = String::from_utf8_lossy(&output.stdout).trim().to_string();
        if !s.is_empty() {
            model = s;
        }
    }
    if let Ok(output) = hidden_command("powershell")
        .args(["-NoProfile", "-Command", "(Get-ItemProperty 'HKLM:\\HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0' -ErrorAction SilentlyContinue).ProcessorNameString"])
        .output()
    {
        let cpu = String::from_utf8_lossy(&output.stdout).trim().to_string();
        if !cpu.is_empty() {
            if model.is_empty() {
                model = cpu;
            } else {
                model = format!("{} ({})", model, cpu);
            }
        }
    }
    if model.is_empty() {
        String::from("Windows 11 Workstation")
    } else {
        model
    }
}

/// Query active physical network interfaces to auto-detect the primary MAC address.
pub fn detect_primary_mac_address() -> Option<String> {
    if let Ok(output) = hidden_command("powershell")
        .args([
            "-NoProfile",
            "-Command",
            "Get-NetAdapter -ErrorAction SilentlyContinue | Where-Object { $_.Status -eq 'Up' -and -not $_.Virtual } | Select-Object -ExpandProperty MacAddress -First 1",
        ])
        .output()
    {
        let s = String::from_utf8_lossy(&output.stdout)
            .trim()
            .to_lowercase()
            .replace('-', ":");
        if s.len() == 17 {
            return Some(s);
        }
    }
    None
}
