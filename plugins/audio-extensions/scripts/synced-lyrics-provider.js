// SPDX-License-Identifier: GPL-3.0-only
// First-party QuickJS audio extension: Synced Lyrics Provider (compatible with media-core & Media Hub).
(function (global) {
  'use strict';

  var MANIFEST = Object.freeze({
    id: 'synced-lyrics-provider',
    provider: 'lyrics',
    version: '1.0.0',
    api_version: 1,
    capabilities: ['lyrics', 'offset-sync'],
    host_route: '/api/v1/lyrics',
  });

  function _hostApi(apiArg) {
    return apiArg || (typeof global.mediahub !== 'undefined' ? global.mediahub : null);
  }

  function parseLrcText(raw, offsetMs) {
    var shift = Math.max(-10000, Math.min(10000, Number(offsetMs || 0)));
    var lines = [];
    var rows = String(raw || '').split(/\r?\n/);
    for (var i = 0; i < rows.length; i++) {
      var m = rows[i].trim().match(/^\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?\](.*)$/);
      if (!m) continue;
      var text = String(m[4] || '').trim();
      if (!text) continue;
      var frac = m[3] || '';
      var ms = frac.length === 1 ? Number(frac) * 100 : (frac.length === 2 ? Number(frac) * 10 : Number(frac.slice(0, 3) || 0));
      var start = Math.max(0, Number(m[1]) * 60000 + Number(m[2]) * 1000 + ms + shift);
      lines.push({ start_ms: start, original: text });
    }
    lines.sort(function (a, b) { return a.start_ms - b.start_ms; });
    for (var j = 0; j < lines.length; j++) {
      lines[j].end_ms = j + 1 < lines.length ? Math.max(lines[j].start_ms + 300, lines[j + 1].start_ms) : lines[j].start_ms + 4000;
    }
    return lines;
  }

  function lyrics(input, apiArg) {
    var api = _hostApi(apiArg);
    var title = String((input && input.title) || '').trim();
    var artist = String((input && input.artist) || '').trim();
    var durationS = Number((input && (input.duration_s || input.duration)) || 0);
    if (!title) return null;

    var offsetKey = 'offset:' + artist.toLowerCase() + ':' + title.toLowerCase();
    var offsetMs = 0;
    if (api && api.storage && typeof api.storage.get === 'function') {
      try { offsetMs = Number(api.storage.get(offsetKey) || 0); } catch (_e) { offsetMs = 0; }
    }
    if (api && api.http && typeof api.http.get === 'function') {
      try {
        var qs = 'track_name=' + encodeURIComponent(title) + '&artist_name=' + encodeURIComponent(artist);
        if (durationS > 0) qs += '&duration=' + Math.round(durationS);
        var resp = api.http.get('https://lrclib.net/api/get?' + qs);
        if (resp && Number(resp.status) >= 200 && Number(resp.status) < 300) {
          var data = typeof resp.json === 'function' ? resp.json() : JSON.parse(resp.body || '{}');
          var synced = String((data && data.syncedLyrics) || '');
          var plain = String((data && data.plainLyrics) || '');
          var parsed = synced ? parseLrcText(synced, offsetMs) : [];
          if (parsed.length || plain) {
            return {
              provider: 'lrclib',
              title: title,
              artist: artist,
              offset_ms: offsetMs,
              lines: parsed,
              plain: plain,
            };
          }
        }
      } catch (_e) { /* fall back to host */ }
    }
    return {
      provider: MANIFEST.provider,
      title: title,
      artist: artist,
      offset_ms: offsetMs,
      delegated_to_host: true,
      route: MANIFEST.host_route,
      lines: [],
    };
  }

  function status() {
    return { ok: true, id: MANIFEST.id, provider: MANIFEST.provider, version: MANIFEST.version };
  }

  var ext = {
    manifest: MANIFEST,
    describe: function () { return MANIFEST; },
    parseLrcText: parseLrcText,
    lyrics: lyrics,
    status: status,
  };

  if (typeof global.mediahub !== 'undefined' && typeof global.mediahub.provide === 'function') {
    global.mediahub.provide('lyrics', function (t) { return lyrics(t, global.mediahub); });
    global.mediahub.provide('status', status);
  }
  global.extension = ext;
  if (typeof module !== 'undefined' && module && module.exports) {
    module.exports = ext;
  }
  return JSON.stringify(MANIFEST);
})(typeof globalThis !== 'undefined' ? globalThis : this);
