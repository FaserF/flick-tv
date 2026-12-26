// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: Redroid Virtual Notifications (schema v2.0)

var DEFAULT_MUTED_PACKAGES = {
  'android': true,
  'com.android.systemui': true,
  'com.android.vending': true,
  'com.google.android.gms': true
};

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _buildMutedMap(opts) {
  var map = {};
  if (opts.mute_system_packages !== false) {
    for (var k in DEFAULT_MUTED_PACKAGES) {
      if (Object.prototype.hasOwnProperty.call(DEFAULT_MUTED_PACKAGES, k)) {
        map[k] = true;
      }
    }
  }
  var custom = (typeof opts.muted_packages === 'string') ? opts.muted_packages : '';
  var parts = custom.split(',');
  for (var i = 0; i < parts.length; i++) {
    var pkg = parts[i].trim().toLowerCase();
    if (pkg) map[pkg] = true;
  }
  return map;
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'redroid', isolated: true, items: [], skipped: 0, reason: 'disabled' };
  }
  var deviceId = (ctx && ctx.device_id) ? String(ctx.device_id) : 'redroid-virtual';
  var events = _asArray(ctx && ctx.events);
  var muted = _buildMutedMap(opts);
  var strictIsolation = opts.strict_isolation !== false;
  var forwardActions = opts.forward_actions !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var pkg = String(ev.package_name || ev.package || '').trim().toLowerCase();
    if (pkg && muted[pkg]) { skipped++; continue; }

    var osKey = String(ev.os_key || ev.key || ev.id || ('rd_' + i));
    var originKeys = {};
    originKeys[deviceId] = osKey;
    var prio = (typeof ev.priority === 'number') ? ev.priority : 2;
    if (prio < 1) prio = 1;
    if (prio > 5) prio = 5;

    var actions = [];
    if (forwardActions) {
      var rawActions = _asArray(ev.actions);
      for (var j = 0; j < rawActions.length; j++) {
        var a = rawActions[j];
        if (!a || typeof a !== 'object') continue;
        actions.push({
          id: String(a.id || ('rd_action_' + j)),
          label: String(a.label || a.title || a.id || ('Action ' + (j + 1))),
          type: a.reply ? 'reply' : 'action',
          requires_input: Boolean(a.reply)
        });
      }
    }

    items.push({
      schema_version: '2.0',
      id: 'rd_' + osKey,
      source: 'redroid',
      isolated: strictIsolation,
      device_id: deviceId,
      os_key: osKey,
      origin_os_keys: originKeys,
      package_name: pkg,
      app_name: String(ev.app_name || ev.app || pkg || 'Redroid App'),
      title: String(ev.title || '').trim(),
      body: String(ev.body || ev.text || '').trim(),
      category: String(ev.category || 'redroid').trim().toLowerCase(),
      priority: prio,
      can_reply: Boolean(ev.can_reply),
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'redroid',
    isolated: strictIsolation,
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'redroid', isolated: true, error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var osKey = String(act.os_key || act.item_id || '');
  if (!actionId || !osKey) {
    return { ok: false, source: 'redroid', isolated: true, error: 'missing_action_or_target' };
  }
  return {
    ok: true,
    source: 'redroid',
    isolated: opts.strict_isolation !== false,
    item_id: String(act.item_id || ('rd_' + osKey)),
    os_key: osKey,
    action_id: actionId,
    device_id: (ctx && ctx.device_id) ? String(ctx.device_id) : 'redroid-virtual',
    dispatch: 'redroid_action_roundtrip'
  };
}

function onNotificationSourceDismiss(item, ctx) {
  var opts = _opts(ctx);
  var target = item && typeof item === 'object' ? item : {};
  var osKey = String(target.os_key || target.id || '');
  if (!osKey) {
    return { ok: false, source: 'redroid', isolated: true, error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'redroid',
    isolated: opts.strict_isolation !== false,
    item_id: String(target.id || ('rd_' + osKey)),
    os_key: osKey,
    broadcast_dismiss: false,
    dispatch: 'redroid_dismiss'
  };
}
