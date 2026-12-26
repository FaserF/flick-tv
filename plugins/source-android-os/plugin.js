// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: Android OS Notifications (schema v2.0)

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _normalizeAction(act, idx) {
  if (!act || typeof act !== 'object') return null;
  var id = act.id ? String(act.id) : ('action_' + idx);
  return {
    id: id,
    label: act.label ? String(act.label) : (act.title ? String(act.title) : id),
    type: act.reply ? 'reply' : (act.type ? String(act.type) : 'action'),
    requires_input: Boolean(act.reply || act.requires_input)
  };
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'android_os', items: [], skipped: 0, reason: 'disabled' };
  }
  var deviceId = (ctx && ctx.device_id) ? String(ctx.device_id) : 'android-device';
  var events = _asArray(ctx && ctx.events);
  var includeSilent = opts.include_silent === true;
  var forwardReply = opts.forward_reply_actions !== false;
  var groupByPkg = opts.group_by_package !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    if (!includeSilent && (ev.silent === true || ev.importance === 1)) { skipped++; continue; }
    if (ev.ongoing === true && ev.allow_ongoing !== true) { skipped++; continue; }

    var osKey = String(ev.os_key || ev.key || ev.id || ('android_' + i));
    var pkg = String(ev.package_name || ev.package || '').trim().toLowerCase();
    var originKeys = {};
    originKeys[deviceId] = osKey;
    var rawActions = _asArray(ev.actions);
    var actions = [];
    for (var j = 0; j < rawActions.length; j++) {
      var mapped = _normalizeAction(rawActions[j], j);
      if (!mapped) continue;
      if (!forwardReply && mapped.type === 'reply') continue;
      actions.push(mapped);
    }

    var canReply = forwardReply && (ev.can_reply === true || actions.some(function (a) { return a.type === 'reply'; }));
    var prio = (typeof ev.priority === 'number') ? ev.priority : 3;
    if (prio < 1) prio = 1;
    if (prio > 5) prio = 5;

    items.push({
      schema_version: '2.0',
      id: 'aos_' + osKey,
      source: 'android_os',
      device_id: deviceId,
      os_key: osKey,
      origin_os_keys: originKeys,
      package_name: pkg,
      app_name: String(ev.app_name || ev.app || pkg || 'Android App'),
      title: String(ev.title || '').trim(),
      body: String(ev.body || ev.text || '').trim(),
      category: String(ev.category || 'system').trim().toLowerCase(),
      group_key: groupByPkg ? (ev.group_key || pkg || 'android') : String(ev.group_key || osKey),
      priority: prio,
      can_reply: canReply,
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'android_os',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'android_os', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var osKey = String(act.os_key || act.item_id || '');
  if (!actionId || !osKey) {
    return { ok: false, source: 'android_os', error: 'missing_action_or_target' };
  }
  if (actionId === 'reply' && opts.forward_reply_actions === false) {
    return { ok: false, source: 'android_os', error: 'reply_disabled' };
  }
  if (actionId === 'reply' && !String(act.reply_text || '').trim()) {
    return { ok: false, source: 'android_os', error: 'empty_reply_text' };
  }
  return {
    ok: true,
    source: 'android_os',
    item_id: String(act.item_id || ('aos_' + osKey)),
    os_key: osKey,
    action_id: actionId,
    device_id: (ctx && ctx.device_id) ? String(ctx.device_id) : 'android-device',
    dispatch: 'android_status_bar_action',
    reply_text: (actionId === 'reply') ? String(act.reply_text || '').trim() : null
  };
}

function onNotificationSourceDismiss(item, ctx) {
  var opts = _opts(ctx);
  var target = item && typeof item === 'object' ? item : {};
  var osKey = String(target.os_key || target.id || '');
  if (!osKey) {
    return { ok: false, source: 'android_os', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'android_os',
    item_id: String(target.id || ('aos_' + osKey)),
    os_key: osKey,
    origin_os_keys: target.origin_os_keys || {},
    broadcast_dismiss: opts.sync_dismiss !== false,
    dispatch: 'android_cancel_notification'
  };
}
