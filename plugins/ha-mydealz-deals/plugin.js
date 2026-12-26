// SPDX-License-Identifier: GPL-3.0-only
// Built-in opt-in notification_source plugin: MyDealz Deals (schema v2.0)

var TEMP_RE = /(-?\d{1,5})\s*(?:°|deg(?:rees)?)/i;
var FREEBIE_RE = /\b(freebie|free|kostenlos|gratis|0(?:[.,]00)?\s*€)\b/i;

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _mutedKeywords(opts) {
  var raw = (typeof opts.muted_keywords === 'string') ? opts.muted_keywords : '';
  var out = [];
  var parts = raw.split(',');
  for (var i = 0; i < parts.length; i++) {
    var kw = parts[i].trim().toLowerCase();
    if (kw) out.push(kw);
  }
  return out;
}

function _extractTemp(ev, text) {
  if (typeof ev.temperature === 'number') return ev.temperature;
  if (typeof ev.temp === 'number') return ev.temp;
  if (typeof ev.degrees === 'number') return ev.degrees;
  var m = TEMP_RE.exec(text);
  return m ? parseInt(m[1], 10) : 0;
}

function _isMuted(text, keywords) {
  var low = text.toLowerCase();
  for (var i = 0; i < keywords.length; i++) {
    if (low.indexOf(keywords[i]) !== -1) return true;
  }
  return false;
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: true, source: 'ha_mydealz_deals', items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var minTemp = (typeof opts.min_temperature === 'number') ? opts.min_temperature : 100;
  var includeFreebies = opts.include_freebies !== false;
  var maxItems = (typeof opts.max_items_per_poll === 'number' && opts.max_items_per_poll > 0) ? opts.max_items_per_poll : 25;
  var muted = _mutedKeywords(opts);
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length && items.length < maxItems; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var title = String(ev.title || '').trim();
    var body = String(ev.description || ev.body || ev.price || '').trim();
    var merchant = String(ev.merchant || ev.shop || '').trim();
    var combined = (title + ' ' + body + ' ' + merchant).trim();

    if (muted.length && _isMuted(combined, muted)) { skipped++; continue; }

    var temp = _extractTemp(ev, combined);
    var isFreebie = ev.is_freebie === true || ev.price === 0 || FREEBIE_RE.test(combined);
    if (temp < minTemp && !(includeFreebies && isFreebie)) {
      skipped++;
      continue;
    }

    var osKey = String(ev.deal_id || ev.id || ('md_' + i));
    var badge = temp ? (temp + '°') : (isFreebie ? 'FREE' : 'DEAL');
    var summary = merchant ? (merchant + ' · ' + body) : body;

    items.push({
      schema_version: '2.0',
      id: 'md_' + osKey,
      source: 'ha_mydealz_deals',
      device_id: 'home_assistant',
      os_key: osKey,
      origin_os_keys: { ha_mydealz_deals: osKey },
      package_name: 'de.mydealz',
      app_name: 'MyDealz',
      title: '[' + badge + '] ' + (title || 'Deal Alert'),
      body: summary.trim(),
      category: isFreebie ? 'freebie' : 'deal',
      temperature: temp,
      is_freebie: isFreebie,
      merchant: merchant || null,
      deal_url: ev.url ? String(ev.url) : null,
      priority: temp >= 500 ? 4 : (temp >= 250 ? 3 : 2),
      can_reply: false,
      actions: [
        { id: 'open_deal', label: 'Open Deal', type: 'action', requires_input: false },
        { id: 'save_deal', label: 'Save', type: 'action', requires_input: false },
        { id: 'mute_merchant', label: 'Mute Shop', type: 'action', requires_input: false }
      ],
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'ha_mydealz_deals',
    items: items,
    skipped: skipped,
    min_temperature: minTemp,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { ok: false, source: 'ha_mydealz_deals', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var dealId = String(act.os_key || act.deal_id || act.item_id || '');
  if (!actionId || !dealId) {
    return { ok: false, source: 'ha_mydealz_deals', error: 'missing_action_or_target' };
  }
  if (actionId === 'mute_merchant') {
    var merchant = String(act.merchant || '').trim().toLowerCase();
    return {
      ok: true,
      source: 'ha_mydealz_deals',
      item_id: String(act.item_id || ('md_' + dealId)),
      os_key: dealId,
      action_id: actionId,
      add_muted_keyword: merchant || null,
      dispatch: 'mydealz_mute_merchant'
    };
  }
  return {
    ok: true,
    source: 'ha_mydealz_deals',
    item_id: String(act.item_id || ('md_' + dealId)),
    os_key: dealId,
    action_id: actionId,
    dispatch: 'mydealz_' + actionId
  };
}

function onNotificationSourceDismiss(item) {
  var target = item && typeof item === 'object' ? item : {};
  var dealId = String(target.os_key || target.deal_id || target.id || '');
  if (!dealId) {
    return { ok: false, source: 'ha_mydealz_deals', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'ha_mydealz_deals',
    item_id: String(target.id || ('md_' + dealId)),
    os_key: dealId,
    broadcast_dismiss: false,
    dispatch: 'mydealz_dismiss_deal'
  };
}
