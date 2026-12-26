// SPDX-License-Identifier: GPL-3.0-only
// Built-in autonomous_assistant plugin: OTP & Parcel Extractor (schema v2.0)

var OTP_KEYWORD_RE = /\b(otp|2fa|verification|verify|passcode|security\s*code|one[\s-]*time|login\s*code|auth\s*code|bestätigungscode|sicherheitscode|einmalcode|verifizierungscode|tan|pin)\b/i;
var OTP_CODE_RE = /\b(\d{4,8})\b/;
var PARCEL_CARRIER_RE = /\b(dhl|dpd|hermes|gls|ups|fedex|deutsche\s*post|packstation|parcel|package|delivery|paket|sendung|zustellung)\b/i;
var TRACKING_ID_RE = /\b([A-Z0-9]{10,22}|JJD\d{12,20}|0034\d{14,18})\b/;
var FLIGHT_KEYWORD_RE = /\b(flight|boarding|gate|delayed|departure|arrival|flug|abflug|ankunft|verspätung)\b/i;
var FLIGHT_NUMBER_RE = /\b([A-Z]{2}\s?\d{2,4})\b/;

function _text(ctx) {
  var title = (ctx && ctx.title) ? String(ctx.title) : '';
  var body = (ctx && ctx.body) ? String(ctx.body) : '';
  return (title + ' ' + body).trim();
}

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _isSuppressed(ctx, kind) {
  var prefs = (ctx && ctx.learned_preferences) ? ctx.learned_preferences : {};
  var pkg = (ctx && ctx.package_name) ? String(ctx.package_name) : '';
  if (prefs.disabled_kinds && prefs.disabled_kinds[kind]) return true;
  if (pkg && prefs.suppressed_packages && prefs.suppressed_packages[pkg]) return true;
  return false;
}

function _parcelProgress(text) {
  var low = text.toLowerCase();
  if (/\b(delivered|zugestellt)\b/.test(low)) return { status: 'delivered', progress: 100 };
  if (/\b(out for delivery|in zustellung|arriving today|heute)\b/.test(low)) return { status: 'out_for_delivery', progress: 80 };
  if (/\b(in transit|unterwegs|shipped|versendet|sorting|paketzentrum)\b/.test(low)) return { status: 'in_transit', progress: 50 };
  if (/\b(label created|ankündigung|announced|prepared)\b/.test(low)) return { status: 'label_created', progress: 15 };
  return { status: 'tracking_update', progress: 35 };
}

function _flightProgress(text) {
  var low = text.toLowerCase();
  if (/\b(landed|gelandet|arrived|angekommen)\b/.test(low)) return { status: 'landed', progress: 100 };
  if (/\b(boarding|gate open)\b/.test(low)) return { status: 'boarding', progress: 75 };
  if (/\b(delayed|verspät|verspaet)\b/.test(low)) return { status: 'delayed', progress: 40 };
  if (/\b(gate|check-in|departure|abflug)\b/.test(low)) return { status: 'scheduled', progress: 25 };
  return { status: 'flight_update', progress: 30 };
}

function onNotificationTriage(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { action: 'pass', handled: false, reason: 'disabled' };
  }
  var content = _text(ctx);
  if (!content) {
    return { action: 'pass', handled: false, reason: 'empty_text' };
  }

  var ttl = (typeof opts.otp_clipboard_ttl_seconds === 'number' && opts.otp_clipboard_ttl_seconds > 0)
    ? opts.otp_clipboard_ttl_seconds
    : 120;
  var activeOnly = opts.otp_active_device_only !== false;

  if (!_isSuppressed(ctx, 'otp') && OTP_KEYWORD_RE.test(content)) {
    var codeMatch = OTP_CODE_RE.exec(content);
    if (codeMatch && codeMatch[1]) {
      return {
        action: 'extract_otp',
        handled: true,
        otp_code: codeMatch[1],
        clipboard_ttl_seconds: ttl,
        active_device_only: activeOnly,
        target_device_id: (ctx && ctx.active_device_id) ? String(ctx.active_device_id) : null,
        suppress_original: false,
        confidence: 0.92
      };
    }
  }

  if (opts.parcel_live_updates !== false && !_isSuppressed(ctx, 'parcel') && PARCEL_CARRIER_RE.test(content)) {
    var carrierMatch = PARCEL_CARRIER_RE.exec(content);
    var trackingMatch = TRACKING_ID_RE.exec(content);
    var pState = _parcelProgress(content);
    return {
      action: 'promote_live_update',
      handled: true,
      live_update: {
        kind: 'parcel',
        carrier: carrierMatch ? carrierMatch[1].toUpperCase() : 'PARCEL',
        tracking_id: trackingMatch ? trackingMatch[1] : null,
        status: pState.status,
        progress_percent: pState.progress,
        android18_live_update: true,
        ongoing: pState.progress < 100
      },
      confidence: trackingMatch ? 0.9 : 0.78
    };
  }

  if (opts.flight_live_updates !== false && !_isSuppressed(ctx, 'flight') && FLIGHT_KEYWORD_RE.test(content)) {
    var flightMatch = FLIGHT_NUMBER_RE.exec(content.toUpperCase());
    if (flightMatch && flightMatch[1]) {
      var fState = _flightProgress(content);
      return {
        action: 'promote_live_update',
        handled: true,
        live_update: {
          kind: 'flight',
          flight_number: flightMatch[1].replace(/\s+/g, ''),
          status: fState.status,
          progress_percent: fState.progress,
          android18_live_update: true,
          ongoing: fState.progress < 100
        },
        confidence: 0.88
      };
    }
  }

  return { action: 'pass', handled: false, reason: 'no_match' };
}

function onAssistantJob(job, ctx) {
  var kind = (job && job.kind) ? String(job.kind) : '';
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  if (kind === 'expire_otp_clipboard') {
    var expiresAt = (job && typeof job.expires_at_ms === 'number') ? job.expires_at_ms : 0;
    return {
      ok: true,
      job: kind,
      should_clear_clipboard: expiresAt > 0 && nowMs >= expiresAt,
      target_device_id: (job && job.target_device_id) ? String(job.target_device_id) : null
    };
  }
  if (kind === 'refresh_live_update') {
    var updateText = (job && job.status_text) ? String(job.status_text) : '';
    var itemKind = (job && job.item_kind === 'flight') ? 'flight' : 'parcel';
    var next = itemKind === 'flight' ? _flightProgress(updateText) : _parcelProgress(updateText);
    return {
      ok: true,
      job: kind,
      item_kind: itemKind,
      status: next.status,
      progress_percent: next.progress,
      ongoing: next.progress < 100
    };
  }
  if (kind === 'summary') {
    var opts = _opts(ctx);
    return {
      ok: true,
      job: kind,
      enabled: opts.enabled !== false,
      parcel_live_updates: opts.parcel_live_updates !== false,
      flight_live_updates: opts.flight_live_updates !== false
    };
  }
  return { ok: false, error: 'Unsupported assistant job: ' + kind };
}

function onReflexFeedback(feedback, ctx) {
  var decision = (feedback && feedback.decision) ? String(feedback.decision) : '';
  var pkg = (feedback && feedback.package_name) ? String(feedback.package_name) : '';
  var targetKind = (feedback && feedback.target_kind) ? String(feedback.target_kind) : '';
  var opts = _opts(ctx);
  if (decision === 'reject_source' || decision === 'suppress_package') {
    return {
      ok: true,
      action: 'persist_suppression',
      package_name: pkg,
      target_kind: targetKind || 'all',
      enabled: opts.enabled !== false
    };
  }
  if (decision === 'allow_source' || decision === 'allow_next_time') {
    return {
      ok: true,
      action: 'clear_suppression',
      package_name: pkg,
      target_kind: targetKind || 'all'
    };
  }
  if (decision === 'confirm') {
    return {
      ok: true,
      action: 'reinforce',
      package_name: pkg,
      target_kind: targetKind || 'otp',
      confidence_delta: 0.05
    };
  }
  return { ok: false, error: 'Unsupported reflex feedback: ' + decision };
}
