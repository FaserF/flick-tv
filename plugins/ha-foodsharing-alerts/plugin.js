// SPDX-License-Identifier: GPL-3.0-only
// Built-in opt-in notification_source plugin: Foodsharing Alerts (schema v2.0)

var BASKET_RE = /\b(basket|essenskorb|food\s*basket|korb)\b/i;
var PICKUP_RE = /\b(pickup|pick-?up|abholung|slot|betrieb|store\s*pickup)\b/i;
var BELL_RE = /\b(bell|glocke|alert|message|nachricht|notification)\b/i;

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _classifyEvent(ev, combined) {
  var explicit = String(ev.kind || ev.type || '').trim().toLowerCase();
  if (explicit === 'basket' || explicit === 'pickup' || explicit === 'bell') {
    return explicit;
  }
  if (BASKET_RE.test(combined)) return 'basket';
  if (PICKUP_RE.test(combined)) return 'pickup';
  if (BELL_RE.test(combined)) return 'bell';
  return 'bell';
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'ha_foodsharing_alerts', items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var includeBaskets = opts.include_baskets !== false;
  var includePickups = opts.include_pickups !== false;
  var includeBells = opts.include_bells !== false;
  var priorityPickups = opts.priority_pickups !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var title = String(ev.title || '').trim();
    var body = String(ev.body || ev.description || ev.message || '').trim();
    var location = String(ev.store || ev.location || ev.address || '').trim();
    var kind = _classifyEvent(ev, title + ' ' + body);

    if (kind === 'basket' && !includeBaskets) { skipped++; continue; }
    if (kind === 'pickup' && !includePickups) { skipped++; continue; }
    if (kind === 'bell' && !includeBells) { skipped++; continue; }

    var osKey = String(ev.alert_id || ev.id || ('fs_' + kind + '_' + i));
    var actions = [{ id: 'open_item', label: 'Open', type: 'action', requires_input: false }];
    if (kind === 'basket') {
      actions.push({ id: 'request_basket', label: 'Request Basket', type: 'action', requires_input: false });
    } else if (kind === 'pickup') {
      actions.push({ id: 'confirm_pickup', label: 'Confirm Slot', type: 'action', requires_input: false });
    } else {
      actions.push({ id: 'mark_read', label: 'Mark Read', type: 'action', requires_input: false });
    }

    var prefix = kind === 'basket' ? 'Basket' : (kind === 'pickup' ? 'Pickup' : 'Bell');
    var prio = (kind === 'pickup' && priorityPickups) ? 4 : (kind === 'basket' ? 3 : 2);
    var detail = location ? (location + (body ? ' · ' + body : '')) : body;

    items.push({
      schema_version: '2.0',
      id: 'fs_' + osKey,
      source: 'ha_foodsharing_alerts',
      device_id: 'home_assistant',
      os_key: osKey,
      origin_os_keys: { ha_foodsharing_alerts: osKey },
      package_name: 'de.foodsharing',
      app_name: 'Foodsharing',
      title: '[' + prefix + '] ' + (title || (prefix + ' Alert')),
      body: detail,
      category: kind,
      location: location || null,
      slot_time: ev.slot_time ? String(ev.slot_time) : null,
      priority: prio,
      can_reply: false,
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'ha_foodsharing_alerts',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'ha_foodsharing_alerts', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var alertId = String(act.os_key || act.alert_id || act.item_id || '');
  if (!actionId || !alertId) {
    return { ok: false, source: 'ha_foodsharing_alerts', error: 'missing_action_or_target' };
  }
  return {
    ok: true,
    source: 'ha_foodsharing_alerts',
    item_id: String(act.item_id || ('fs_' + alertId)),
    os_key: alertId,
    action_id: actionId,
    dispatch: 'foodsharing_' + actionId
  };
}

function onNotificationSourceDismiss(item) {
  var target = item && typeof item === 'object' ? item : {};
  var alertId = String(target.os_key || target.alert_id || target.id || '');
  if (!alertId) {
    return { ok: false, source: 'ha_foodsharing_alerts', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'ha_foodsharing_alerts',
    item_id: String(target.id || ('fs_' + alertId)),
    os_key: alertId,
    broadcast_dismiss: false,
    dispatch: 'foodsharing_mark_read'
  };
}
