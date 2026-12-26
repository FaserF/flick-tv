//! Low-latency WinRT Toast Notification Manager with COM activation callbacks,
//! inline replies, progress data-binding updates, and `History.Remove`.

use serde::{Deserialize, Serialize};
use tokio::sync::broadcast;

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct WinRtToastRequest {
    pub xml: String,
    #[serde(default = "default_aumid")]
    pub app_user_model_id: String,
    #[serde(default)]
    pub tag: String,
    #[serde(default)]
    pub group: String,
    #[serde(default)]
    pub suppress_popup: bool,
    #[serde(default)]
    pub expiration_seconds: Option<u32>,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct WinRtToastProgressRequest {
    pub tag: String,
    pub group: String,
    #[serde(default = "default_aumid")]
    pub app_user_model_id: String,
    pub progress: f64,
    #[serde(default)]
    pub status_text: String,
    #[serde(default)]
    pub value_text: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct ToastActivationEvent {
    pub event: String,
    pub tag: String,
    pub group: String,
    pub arguments: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub reply_text: Option<String>,
}

fn default_aumid() -> String {
    "FaserF.SmartHomeLauncher".to_string()
}

#[cfg(target_os = "windows")]
pub fn send_toast(
    req: &WinRtToastRequest,
    event_tx: &broadcast::Sender<serde_json::Value>,
) -> anyhow::Result<bool> {
    use windows::Data::Xml::Dom::XmlDocument;
    use windows::Foundation::TypedEventHandler;
    use windows::UI::Notifications::{
        ToastActivatedEventArgs, ToastDismissedEventArgs, ToastNotification,
        ToastNotificationManager,
    };
    use windows::core::{HSTRING, Interface};

    let doc = XmlDocument::new()?;
    doc.LoadXml(&HSTRING::from(req.xml.as_str()))?;
    let toast = ToastNotification::CreateToastNotification(&doc)?;
    if !req.tag.is_empty() {
        toast.SetTag(&HSTRING::from(req.tag.as_str()))?;
    }
    if !req.group.is_empty() {
        toast.SetGroup(&HSTRING::from(req.group.as_str()))?;
    }
    if req.suppress_popup {
        toast.SetSuppressPopup(true)?;
    }

    let tag_act = req.tag.clone();
    let group_act = req.group.clone();
    let tx_act = event_tx.clone();
    let _ = toast.Activated(&TypedEventHandler::<ToastNotification, windows::core::IInspectable>::new(
        move |_sender, args| {
            let mut arguments = String::new();
            let mut reply_text: Option<String> = None;
            if let Some(obj) = args.as_ref()
                && let Ok(act) = obj.cast::<ToastActivatedEventArgs>()
            {
                arguments = act.Arguments().map(|h| h.to_string_lossy()).unwrap_or_default();
                if let Ok(input) = act.UserInput()
                    && let Ok(val) = input.Lookup(&HSTRING::from("replyText"))
                    && let Ok(pv) = val.cast::<windows::Foundation::IPropertyValue>()
                    && let Ok(s) = pv.GetString()
                {
                    reply_text = Some(s.to_string_lossy());
                }
            }
            let _ = tx_act.send(serde_json::json!({
                "type": "winrt.toast_activated",
                "tag": tag_act,
                "group": group_act,
                "arguments": arguments,
                "reply_text": reply_text,
            }));
            Ok(())
        },
    ));

    let tag_dis = req.tag.clone();
    let group_dis = req.group.clone();
    let tx_dis = event_tx.clone();
    let _ = toast.Dismissed(&TypedEventHandler::<ToastNotification, ToastDismissedEventArgs>::new(
        move |_sender, _args| {
            let _ = tx_dis.send(serde_json::json!({
                "type": "winrt.toast_dismissed",
                "tag": tag_dis,
                "group": group_dis,
            }));
            Ok(())
        },
    ));

    let notifier = ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(
        req.app_user_model_id.as_str(),
    ))?;
    notifier.Show(&toast)?;
    Ok(true)
}

#[cfg(target_os = "windows")]
pub fn update_toast_progress(req: &WinRtToastProgressRequest) -> anyhow::Result<bool> {
    use windows::UI::Notifications::{NotificationData, ToastNotificationManager};
    use windows::core::HSTRING;

    let data = NotificationData::new()?;
    let values = data.Values()?;
    let clamped = req.progress.clamp(0.0, 1.0);
    values.Insert(&HSTRING::from("progressValue"), &HSTRING::from(format!("{clamped:.3}")))?;
    if !req.status_text.is_empty() {
        values.Insert(&HSTRING::from("progressStatus"), &HSTRING::from(req.status_text.as_str()))?;
    }
    if !req.value_text.is_empty() {
        values.Insert(&HSTRING::from("progressValueString"), &HSTRING::from(req.value_text.as_str()))?;
    }
    let notifier = ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(
        req.app_user_model_id.as_str(),
    ))?;
    let _ = notifier.UpdateWithTagAndGroup(
        &data,
        &HSTRING::from(req.tag.as_str()),
        &HSTRING::from(req.group.as_str()),
    )?;
    Ok(true)
}

#[cfg(target_os = "windows")]
pub fn remove_toast(tag: &str, group: &str, app_user_model_id: &str) -> anyhow::Result<bool> {
    use windows::UI::Notifications::ToastNotificationManager;
    use windows::core::HSTRING;

    let history = ToastNotificationManager::History()?;
    history.RemoveGroupedTagWithId(
        &HSTRING::from(tag),
        &HSTRING::from(group),
        &HSTRING::from(app_user_model_id),
    )?;
    Ok(true)
}

#[cfg(not(target_os = "windows"))]
pub fn send_toast(
    _req: &WinRtToastRequest,
    _event_tx: &broadcast::Sender<serde_json::Value>,
) -> anyhow::Result<bool> {
    Ok(false)
}

#[cfg(not(target_os = "windows"))]
pub fn update_toast_progress(_req: &WinRtToastProgressRequest) -> anyhow::Result<bool> {
    Ok(false)
}

#[cfg(not(target_os = "windows"))]
pub fn remove_toast(_tag: &str, _group: &str, _app_user_model_id: &str) -> anyhow::Result<bool> {
    Ok(false)
}
