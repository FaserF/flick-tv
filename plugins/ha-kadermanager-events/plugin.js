// SPDX-License-Identifier: GPL-3.0-only
// Built-in opt-in notification_source plugin: KaderManager Events (schema v2.0)

var MUTATING_ACTIONS = {
  rsvp: true,
  rsvp_yes: true,
  rsvp_no: true,
  rsvp_maybe: true,
  post_comment: true
};

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _probeCapability(ctx) {
  var opts = _opts(ctx);
  var requested = String(opts.access_mode || 'read_only').trim().toLowerCase();
  var serverCaps = (ctx && ctx.capabilities && typeof ctx.capabilities === 'object') ? ctx.capabilities : null;
  var writeAllowed = requested === 'full_access';
  if (serverCaps && serverCaps.write_enabled === false) {
    writeAllowed = false;
  }
  if (ctx && ctx.write_enabled === false) {
    writeAllowed = false;
  }
  var mode = writeAllowed ? 'full_access' : 'read_only';
  return {
    mode: mode,
    can_poll: true,
    can_rsvp: writeAllowed,
    can_comment: writeAllowed
  };
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  var probe = _probeCapability(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'ha_kadermanager_events', capability: probe, items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var includeEvents = opts.include_events !== false;
  var includeComments = opts.include_comments !== false;
  var remindUnanswered = opts.remind_unanswered !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var kind = String(ev.kind || ev.type || 'event').trim().toLowerCase();
    if (kind === 'comment' && !includeComments) { skipped++; continue; }
    if (kind === 'event' && !includeEvents) { skipped++; continue; }
    if (kind === 'rsvp_reminder' && !remindUnanswered) { skipped++; continue; }

    var osKey = String(ev.event_id || ev.comment_id || ev.id || ('km_' + i));
    var team = String(ev.team || '').trim();
    var title = String(ev.title || (kind === 'comment' ? 'Team Comment' : 'Team Event')).trim();
    var body = String(ev.body || ev.message || ev.comment || '').trim();
    var actions = [{ id: 'open_event', label: 'Open Event', type: 'action', requires_input: false }];
    if (probe.can_rsvp && kind !== 'comment') {
      actions.push({ id: 'rsvp_yes', label: 'Accept', type: 'action', requires_input: false });
      actions.push({ id: 'rsvp_no', label: 'Decline', type: 'action', requires_input: false });
    }
    if (probe.can_comment) {
      actions.push({ id: 'post_comment', label: 'Reply', type: 'reply', requires_input: true });
    }

    items.push({
      schema_version: '2.0',
      id: 'km_' + osKey,
      source: 'ha_kadermanager_events',
      device_id: 'home_assistant',
      os_key: osKey,
      origin_os_keys: { ha_kadermanager_events: osKey },
      package_name: 'de.kadermanager',
      app_name: team ? ('KaderManager · ' + team) : 'KaderManager',
      title: title,
      body: body,
      category: kind,
      team: team || null,
      capability_mode: probe.mode,
      priority: kind === 'rsvp_reminder' ? 4 : 3,
      can_reply: probe.can_comment,
      actions: actions,
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'ha_kadermanager_events',
    capability: probe,
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var probe = _probeCapability(ctx);
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'ha_kadermanager_events', capability: probe, error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  if (actionId === 'probe_capabilities') {
    return { ok: true, source: 'ha_kadermanager_events', capability: probe, capability_mode: probe.mode };
  }
  var osKey = String(act.os_key || act.event_id || act.item_id || '');
  if (!actionId || !osKey) {
    return { ok: false, source: 'ha_kadermanager_events', capability: probe, error: 'missing_action_or_target' };
  }
  if (MUTATING_ACTIONS[actionId] && probe.mode !== 'full_access') {
    return {
      ok: false,
      source: 'ha_kadermanager_events',
      capability: probe,
      capability_mode: probe.mode,
      error: 'read_only_mode',
      action_id: actionId
    };
  }
  return {
    ok: true,
    source: 'ha_kadermanager_events',
    capability: probe,
    capability_mode: probe.mode,
    item_id: String(act.item_id || ('km_' + osKey)),
    os_key: osKey,
    action_id: actionId,
    dispatch: 'kadermanager_' + actionId
  };
}

function onNotificationSourceDismiss(item, ctx) {
  var probe = _probeCapability(ctx);
  var target = item && typeof item === 'object' ? item : {};
  var osKey = String(target.os_key || target.event_id || target.id || '');
  if (!osKey) {
    return { ok: false, source: 'ha_kadermanager_events', capability: probe, error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'ha_kadermanager_events',
    capability: probe,
    item_id: String(target.id || ('km_' + osKey)),
    os_key: osKey,
    broadcast_dismiss: false,
    dispatch: 'kadermanager_dismiss'
  };
}
