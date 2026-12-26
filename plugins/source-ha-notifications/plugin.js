// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: Home Assistant Notifications (schema v2.0)

var CRITICAL_RE = /\b(critical|alarm|smoke|water\s*leak|fire|security|intrusion|sirene|rauchmelder|wasseralarm|einbruch)\b/i;

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'ha_notifications', items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var includePersistent = opts.include_persistent !== false;
  var includeRepairs = opts.include_repairs !== false;
  var promoteCritical = opts.promote_critical !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var kind = String(ev.kind || ev.type || 'persistent').trim().toLowerCase();
    if (kind === 'persistent' && !includePersistent) { skipped++; continue; }
    if (kind === 'repair' && !includeRepairs) { skipped++; continue; }

    var nid = String(ev.notification_id || ev.issue_id || ev.id || ('ha_' + i));
    var title = String(ev.title || ev.name || 'Home Assistant').trim();
    var body = String(ev.message || ev.body || ev.description || '').trim();
    var combined = title + ' ' + body + ' ' + String(ev.severity || '');
    var isCritical = promoteCritical && (ev.severity === 'critical' || ev.severity === 'error' || CRITICAL_RE.test(combined));
    var prio = isCritical ? 5 : (kind === 'repair' ? 4 : 3);
    var actions = [{ id: 'open_ha', label: 'Open in HA', type: 'action', requires_input: false }];
    if (kind === 'persistent') {
      actions.push({ id: 'dismiss_ha', label: 'Dismiss', type: 'action', requires_input: false });
    }

    items.push({
      schema_version: '2.0',
      id: 'han_' + nid,
      source: 'ha_notifications',
      device_id: 'home_assistant',
      os_key: nid,
      origin_os_keys: { home_assistant: nid },
      package_name: 'io.homeassistant.core',
      app_name: kind === 'repair' ? 'HA Repairs' : 'Home Assistant',
      title: title,
      body: body,
      category: isCritical ? 'alarm' : kind,
      priority: prio,
      can_reply: false,
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'ha_notifications',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'ha_notifications', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var nid = String(act.os_key || act.notification_id || act.item_id || '');
  if (!actionId || !nid) {
    return { ok: false, source: 'ha_notifications', error: 'missing_action_or_target' };
  }
  if (actionId === 'dismiss_ha') {
    return {
      ok: true,
      source: 'ha_notifications',
      item_id: String(act.item_id || ('han_' + nid)),
      os_key: nid,
      action_id: actionId,
      ha_service: 'persistent_notification.dismiss',
      service_data: { notification_id: nid }
    };
  }
  return {
    ok: true,
    source: 'ha_notifications',
    item_id: String(act.item_id || ('han_' + nid)),
    os_key: nid,
    action_id: actionId,
    dispatch: 'ha_panel_open'
  };
}

function onNotificationSourceDismiss(item, ctx) {
  var opts = _opts(ctx);
  var target = item && typeof item === 'object' ? item : {};
  var nid = String(target.os_key || target.notification_id || target.id || '');
  if (!nid) {
    return { ok: false, source: 'ha_notifications', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'ha_notifications',
    item_id: String(target.id || ('han_' + nid)),
    os_key: nid,
    broadcast_dismiss: opts.sync_dismiss !== false,
    ha_service: 'persistent_notification.dismiss',
    service_data: { notification_id: nid }
  };
}
