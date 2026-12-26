//! Axum HTTP route handlers for `/api/v1/winrt/*` endpoints.

use axum::extract::{Path, Query, State};
use axum::http::StatusCode;
use axum::response::IntoResponse;
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use serde::Deserialize;
use serde_json::json;

use crate::homeassistant::ApiContext;
use crate::winrt_smtc::{SmtcUpdateRequest, update_smtc};
use crate::winrt_system::{WindowsHelloRequest, read_ui_settings, verify_windows_hello};
use crate::winrt_toasts::{
    WinRtToastProgressRequest, WinRtToastRequest, remove_toast, send_toast, update_toast_progress,
};

#[derive(Debug, Deserialize)]
pub struct RemoveToastQuery {
    #[serde(default)]
    pub group: String,
    #[serde(default = "default_aumid")]
    pub app_user_model_id: String,
}

fn default_aumid() -> String {
    "FaserF.SmartHomeLauncher".to_string()
}

pub fn winrt_routes() -> Router<ApiContext> {
    Router::new()
        .route("/api/v1/winrt/smtc", post(handle_winrt_smtc))
        .route("/api/v1/winrt/toast", post(handle_winrt_toast))
        .route(
            "/api/v1/winrt/toast/progress",
            post(handle_winrt_toast_progress),
        )
        .route("/api/v1/winrt/toast/{tag}", delete(handle_winrt_toast_remove))
        .route("/api/v1/winrt/ui-settings", get(handle_winrt_ui_settings))
        .route("/api/v1/winrt/hello/verify", post(handle_winrt_hello_verify))
}

async fn handle_winrt_smtc(
    State(ctx): State<ApiContext>,
    Json(req): Json<SmtcUpdateRequest>,
) -> impl IntoResponse {
    match update_smtc(&req, &ctx.winrt_event_tx) {
        Ok(ok) => (StatusCode::OK, Json(json!({ "ok": ok }))),
        Err(err) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "ok": false, "error": err.to_string() })),
        ),
    }
}

async fn handle_winrt_toast(
    State(ctx): State<ApiContext>,
    Json(req): Json<WinRtToastRequest>,
) -> impl IntoResponse {
    match send_toast(&req, &ctx.winrt_event_tx) {
        Ok(ok) => (StatusCode::OK, Json(json!({ "ok": ok }))),
        Err(err) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "ok": false, "error": err.to_string() })),
        ),
    }
}

async fn handle_winrt_toast_progress(
    Json(req): Json<WinRtToastProgressRequest>,
) -> impl IntoResponse {
    match update_toast_progress(&req) {
        Ok(ok) => (StatusCode::OK, Json(json!({ "ok": ok }))),
        Err(err) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "ok": false, "error": err.to_string() })),
        ),
    }
}

async fn handle_winrt_toast_remove(
    Path(tag): Path<String>,
    Query(q): Query<RemoveToastQuery>,
) -> impl IntoResponse {
    match remove_toast(&tag, &q.group, &q.app_user_model_id) {
        Ok(ok) => (StatusCode::OK, Json(json!({ "ok": ok }))),
        Err(err) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "ok": false, "error": err.to_string() })),
        ),
    }
}

async fn handle_winrt_ui_settings() -> impl IntoResponse {
    (StatusCode::OK, Json(read_ui_settings()))
}

async fn handle_winrt_hello_verify(Json(req): Json<WindowsHelloRequest>) -> impl IntoResponse {
    let message = req.message;
    let res = tokio::task::spawn_blocking(move || verify_windows_hello(&message))
        .await
        .unwrap_or_else(|_| crate::winrt_system::WindowsHelloResponse {
            verified: false,
            status: "join_error".to_string(),
        });
    (StatusCode::OK, Json(res))
}
