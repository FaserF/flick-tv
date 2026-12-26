// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: System & Live Updates (schema v2.0)

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'system_live', items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var includeUpdates = opts.include_updates !== false;
  var includeConn = opts.include_connectivity !== false;
  var includeProgress = opts.include_progress_cards !== false;
  var promoteLive = opts.promote_live_updates !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var kind = String(ev.kind || ev.category || 'update').trim().toLowerCase();
    if (kind === 'update' && !includeUpdates) { skipped++; continue; }
    if (kind === 'connectivity' && !includeConn) { skipped++; continue; }
    if (kind === 'progress' && !includeProgress) { skipped++; continue; }

    var osKey = String(ev.id || ev.os_key || ('sys_' + i));
    var hasProgress = (typeof ev.progress === 'number');
    var isLive = promoteLive && (hasProgress || ev.ongoing === true || ev.live_update === true);
    var actions = [{ id: 'open', label: 'Open Details', type: 'action', requires_input: false }];
    if (ev.retryable === true) {
      actions.push({ id: 'retry', label: 'Retry', type: 'action', requires_input: false });
    }
    if (hasProgress && ev.cancellable !== false) {
      actions.push({ id: 'cancel', label: 'Cancel', type: 'action', requires_input: false });
    }

    items.push({
      schema_version: '2.0',
      id: 'sys_' + osKey,
      source: 'system_live',
      device_id: (ctx && ctx.device_id) ? String(ctx.device_id) : 'launcher',
      os_key: osKey,
      origin_os_keys: { system_live: osKey },
      package_name: 'de.faserf.launcher.system',
      app_name: 'System & Live Updates',
      title: String(ev.title || 'System Update').trim(),
      body: String(ev.body || ev.message || '').trim(),
      category: kind,
      priority: isLive ? 4 : (ev.severity === 'error' ? 4 : 2),
      live_update: isLive,
      progress: hasProgress ? Math.max(0, Math.min(100, ev.progress)) : null,
      can_reply: false,
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'system_live',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'system_live', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var osKey = String(act.os_key || act.item_id || '');
  if (!actionId || !osKey) {
    return { ok: false, source: 'system_live', error: 'missing_action_or_target' };
  }
  return {
    ok: true,
    source: 'system_live',
    item_id: String(act.item_id || ('sys_' + osKey)),
    os_key: osKey,
    action_id: actionId,
    dispatch: 'system_live_action'
  };
}

function onNotificationSourceDismiss(item) {
  var target = item && typeof item === 'object' ? item : {};
  var osKey = String(target.os_key || target.id || '');
  if (!osKey) {
    return { ok: false, source: 'system_live', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'system_live',
    item_id: String(target.id || ('sys_' + osKey)),
    os_key: osKey,
    broadcast_dismiss: false,
    dispatch: 'system_live_dismiss'
  };
}
