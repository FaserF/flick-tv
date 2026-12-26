// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: Wellbeing & Eye Care Reminders (schema v2.0)

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'wellbeing', items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var includeScreen = opts.include_screen_time !== false;
  var includeBreaks = opts.include_break_reminders !== false;
  var includeBedtime = opts.include_bedtime_cues !== false;
  var snoozeMins = (typeof opts.quiet_snooze_minutes === 'number') ? opts.quiet_snooze_minutes : 15;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var kind = String(ev.kind || ev.category || 'break').trim().toLowerCase();
    if (kind === 'screen_time' && !includeScreen) { skipped++; continue; }
    if ((kind === 'break' || kind === 'eye_care' || kind === 'hydration') && !includeBreaks) { skipped++; continue; }
    if ((kind === 'bedtime' || kind === 'wind_down') && !includeBedtime) { skipped++; continue; }

    var osKey = String(ev.id || ev.os_key || ('wb_' + i));
    items.push({
      schema_version: '2.0',
      id: 'wb_' + osKey,
      source: 'wellbeing',
      device_id: (ctx && ctx.device_id) ? String(ctx.device_id) : 'launcher',
      os_key: osKey,
      origin_os_keys: { wellbeing: osKey },
      package_name: 'de.faserf.wellbeing',
      app_name: 'Eye Care & Wellbeing',
      title: String(ev.title || 'Wellbeing Reminder').trim(),
      body: String(ev.body || ev.message || '').trim(),
      category: 'reminder',
      sub_category: kind,
      priority: kind === 'bedtime' ? 3 : 2,
      can_reply: false,
      actions: [
        { id: 'start_break', label: 'Start Break', type: 'action', requires_input: false },
        { id: 'snooze', label: 'Snooze ' + snoozeMins + 'm', type: 'action', requires_input: false },
        { id: 'acknowledge', label: 'Got it', type: 'action', requires_input: false }
      ],
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'wellbeing',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'wellbeing', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var osKey = String(act.os_key || act.item_id || '');
  if (!actionId || !osKey) {
    return { ok: false, source: 'wellbeing', error: 'missing_action_or_target' };
  }
  var snoozeMins = (typeof opts.quiet_snooze_minutes === 'number') ? opts.quiet_snooze_minutes : 15;
  return {
    ok: true,
    source: 'wellbeing',
    item_id: String(act.item_id || ('wb_' + osKey)),
    os_key: osKey,
    action_id: actionId,
    snooze_minutes: (actionId === 'snooze') ? snoozeMins : null,
    dispatch: 'wellbeing_reminder_action'
  };
}

function onNotificationSourceDismiss(item) {
  var target = item && typeof item === 'object' ? item : {};
  var osKey = String(target.os_key || target.id || '');
  if (!osKey) {
    return { ok: false, source: 'wellbeing', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'wellbeing',
    item_id: String(target.id || ('wb_' + osKey)),
    os_key: osKey,
    soft_dismiss: true,
    broadcast_dismiss: false,
    dispatch: 'wellbeing_dismiss'
  };
}
