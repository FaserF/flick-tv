// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: Windows OS Notifications (schema v2.0)

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'windows_os', items: [], skipped: 0, reason: 'disabled' };
  }
  var deviceId = (ctx && ctx.device_id) ? String(ctx.device_id) : 'windows-desktop';
  var events = _asArray(ctx && ctx.events);
  var includeHistory = opts.include_toast_history !== false;
  var forwardActions = opts.forward_actions !== false;
  var dedupeByTag = opts.dedupe_by_tag !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var seenTags = {};
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    if (!includeHistory && ev.from_history === true) { skipped++; continue; }

    var tag = String(ev.tag || ev.os_key || ev.id || ('win_' + i));
    var group = String(ev.group || ev.app_id || 'windows');
    var dedupeKey = group + '::' + tag;
    if (dedupeByTag && seenTags[dedupeKey]) { skipped++; continue; }
    seenTags[dedupeKey] = true;

    var originKeys = {};
    originKeys[deviceId] = tag;
    var actions = [];
    if (forwardActions) {
      var rawActions = _asArray(ev.actions);
      for (var j = 0; j < rawActions.length; j++) {
        var a = rawActions[j];
        if (!a || typeof a !== 'object') continue;
        var aid = String(a.id || a.arguments || ('toast_action_' + j));
        actions.push({
          id: aid,
          label: String(a.label || a.content || aid),
          type: a.input ? 'reply' : 'action',
          requires_input: Boolean(a.input)
        });
      }
    }

    var prio = (typeof ev.priority === 'number') ? ev.priority : 3;
    if (prio < 1) prio = 1;
    if (prio > 5) prio = 5;

    items.push({
      schema_version: '2.0',
      id: 'wos_' + tag,
      source: 'windows_os',
      device_id: deviceId,
      os_key: tag,
      origin_os_keys: originKeys,
      package_name: String(ev.app_id || ev.package_name || 'windows.toast').toLowerCase(),
      app_name: String(ev.app_name || ev.app_id || 'Windows App'),
      title: String(ev.title || '').trim(),
      body: String(ev.body || ev.text || '').trim(),
      category: String(ev.category || 'toast').trim().toLowerCase(),
      group_key: group,
      priority: prio,
      can_reply: actions.some(function (x) { return x.type === 'reply'; }),
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'windows_os',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'windows_os', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var tag = String(act.os_key || act.tag || act.item_id || '');
  if (!actionId || !tag) {
    return { ok: false, source: 'windows_os', error: 'missing_action_or_target' };
  }
  return {
    ok: true,
    source: 'windows_os',
    item_id: String(act.item_id || ('wos_' + tag)),
    os_key: tag,
    action_id: actionId,
    device_id: (ctx && ctx.device_id) ? String(ctx.device_id) : 'windows-desktop',
    dispatch: 'windows_toast_activate'
  };
}

function onNotificationSourceDismiss(item, ctx) {
  var opts = _opts(ctx);
  var target = item && typeof item === 'object' ? item : {};
  var tag = String(target.os_key || target.tag || target.id || '');
  if (!tag) {
    return { ok: false, source: 'windows_os', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'windows_os',
    item_id: String(target.id || ('wos_' + tag)),
    os_key: tag,
    group_key: target.group_key ? String(target.group_key) : null,
    origin_os_keys: target.origin_os_keys || {},
    broadcast_dismiss: opts.sync_dismiss !== false,
    dispatch: 'windows_toast_remove'
  };
}
