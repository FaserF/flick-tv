// SPDX-License-Identifier: GPL-3.0-only
// Built-in opt-in notification_source plugin: Mail Hub Notifications (schema v2.0)

var SUBJECT_PREFIX_RE = /^(?:(?:re|fwd?|aw|wg)\s*:\s*)+/i;
var NEWSLETTER_RE = /\b(unsubscribe|abbestellen|newsletter|digest|weekly\s+roundup|mailing\s+list|view\s+in\s+browser|no-?reply)\b/i;
var KEEPALIVE_RE = /\b(keepalive|overdue|imap\s+error|sync\s+failed|stale)\b/i;

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _normalizeSubject(subject) {
  return String(subject || '').trim().replace(SUBJECT_PREFIX_RE, '').trim();
}

function _isNewsletter(ev, subject, body, sender) {
  var headers = (ev.headers && typeof ev.headers === 'object') ? ev.headers : {};
  if (headers['list-unsubscribe'] || headers.list_unsubscribe) return true;
  var prec = String(headers.precedence || '').toLowerCase();
  if (prec === 'bulk' || prec === 'list' || prec === 'junk') return true;
  if (String(ev.category || '').toLowerCase() === 'newsletter') return true;
  return NEWSLETTER_RE.test(subject + ' ' + body + ' ' + sender);
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'ha_mail_hub_notify', items: [], skipped: 0, coalesced: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var coalesce = opts.coalesce_threads !== false;
  var classifyNl = opts.classify_newsletters !== false;
  var muteNl = opts.mute_newsletters === true;
  var promoteKeepalive = opts.promote_keepalive_alerts !== false;
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var threadMap = {};
  var items = [];
  var skipped = 0;
  var coalesced = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }

    var msgId = String(ev.message_id || ev.id || ('mail_' + i));
    var rawSubject = String(ev.subject || ev.title || '(No subject)').trim();
    var normSubject = _normalizeSubject(rawSubject) || '(No subject)';
    var body = String(ev.snippet || ev.body || ev.text || '').trim();
    var sender = String(ev.from || ev.sender || 'Unknown').trim();
    var isKeepalive = promoteKeepalive && (ev.kind === 'keepalive' || KEEPALIVE_RE.test(rawSubject + ' ' + body));
    var isNewsletter = !isKeepalive && classifyNl && _isNewsletter(ev, rawSubject, body, sender);

    if (isNewsletter && muteNl) { skipped++; continue; }

    var threadKey = String(ev.thread_id || normSubject.toLowerCase());
    var ts = (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs;

    if (coalesce && Object.prototype.hasOwnProperty.call(threadMap, threadKey)) {
      var existing = threadMap[threadKey];
      existing.coalesced_count += 1;
      existing.message_ids.push(msgId);
      existing.timestamp_ms = Math.max(existing.timestamp_ms, ts);
      existing.title = normSubject + ' (' + existing.coalesced_count + ')';
      existing.body = sender + ': ' + body;
      coalesced += 1;
      continue;
    }

    var actions = [
      { id: 'open_thread', label: 'Open', type: 'action', requires_input: false },
      { id: 'mark_read', label: 'Mark Read', type: 'action', requires_input: false },
      { id: 'archive', label: 'Archive', type: 'action', requires_input: false }
    ];
    if (isNewsletter) {
      actions.push({ id: 'unsubscribe_hint', label: 'Unsubscribe', type: 'action', requires_input: false });
    }

    var item = {
      schema_version: '2.0',
      id: 'mh_' + threadKey.replace(/[^a-z0-9_-]/gi, '_').slice(0, 48),
      source: 'ha_mail_hub_notify',
      device_id: 'home_assistant',
      os_key: threadKey,
      origin_os_keys: { ha_mail_hub_notify: msgId },
      package_name: 'ha.mail_hub',
      app_name: 'Mail Hub',
      title: normSubject,
      body: sender + ': ' + body,
      category: isKeepalive ? 'alarm' : (isNewsletter ? 'newsletter' : 'email'),
      thread_id: threadKey,
      message_ids: [msgId],
      coalesced_count: 1,
      is_newsletter: isNewsletter,
      is_keepalive: isKeepalive,
      sender: sender,
      priority: isKeepalive ? 5 : (isNewsletter ? 1 : 3),
      can_reply: false,
      actions: actions,
      timestamp_ms: ts
    };
    if (coalesce) {
      threadMap[threadKey] = item;
    }
    items.push(item);
  }

  return {
    ok: true,
    source: 'ha_mail_hub_notify',
    items: items,
    skipped: skipped,
    coalesced: coalesced,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'ha_mail_hub_notify', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var threadId = String(act.thread_id || act.os_key || act.item_id || '');
  if (!actionId || !threadId) {
    return { ok: false, source: 'ha_mail_hub_notify', error: 'missing_action_or_target' };
  }
  return {
    ok: true,
    source: 'ha_mail_hub_notify',
    item_id: String(act.item_id || threadId),
    os_key: threadId,
    action_id: actionId,
    dispatch: 'mail_hub_' + actionId
  };
}

function onNotificationSourceDismiss(item) {
  var target = item && typeof item === 'object' ? item : {};
  var threadId = String(target.thread_id || target.os_key || target.id || '');
  if (!threadId) {
    return { ok: false, source: 'ha_mail_hub_notify', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'ha_mail_hub_notify',
    item_id: String(target.id || threadId),
    os_key: threadId,
    broadcast_dismiss: false,
    dispatch: 'mail_hub_mark_read'
  };
}
