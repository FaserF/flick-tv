// SPDX-License-Identifier: GPL-3.0-only
// First-party QuickJS audio extension: SoundCloud Audio Source (compatible with media-core & Media Hub).
(function (global) {
  'use strict';

  var MANIFEST = Object.freeze({
    id: 'soundcloud-bridge',
    provider: 'soundcloud',
    version: '1.0.0',
    api_version: 1,
    capabilities: ['search', 'playlists', 'range-stream'],
    host_route: '/api/v1/search?source=soundcloud',
  });

  function _hostApi(apiArg) {
    return apiArg || (typeof global.mediahub !== 'undefined' ? global.mediahub : null);
  }

  function _clientId(api) {
    if (api && api.settings && typeof api.settings.get === 'function') {
      try { return String(api.settings.get('client_id') || '').trim(); } catch (_e) { return ''; }
    }
    return '';
  }

  function search(input, apiArg) {
    var api = _hostApi(apiArg);
    var query = String((input && input.query) || '').trim();
    var limit = Math.max(1, Math.min(30, Number((input && input.limit) || 20)));
    if (!query) return { provider: MANIFEST.provider, query: '', items: [] };
    if (api && api.storage && typeof api.storage.set === 'function') {
      try { api.storage.set('last_query', query); } catch (_e) { /* optional */ }
    }
    var cid = _clientId(api);
    if (cid && api && api.http && typeof api.http.get === 'function') {
      try {
        var url = 'https://api-v2.soundcloud.com/search/tracks?q=' + encodeURIComponent(query) + '&limit=' + limit + '&client_id=' + encodeURIComponent(cid);
        var resp = api.http.get(url);
        if (resp && Number(resp.status) >= 200 && Number(resp.status) < 300) {
          var data = typeof resp.json === 'function' ? resp.json() : JSON.parse(resp.body || '{}');
          var col = (data && data.collection) || [];
          var items = col.map(function (it) {
            return {
              id: String(it.id || ''),
              title: String(it.title || ''),
              artist: String((it.user && it.user.username) || ''),
              duration_s: Math.round(Number(it.duration || 0) / 1000),
              artwork: String(it.artwork_url || '').replace('-large', '-t500x500'),
              permalink_url: String(it.permalink_url || ''),
              provider: MANIFEST.provider,
              type: 'track',
            };
          }).filter(function (it) { return Boolean(it.id && it.title); });
          return { provider: MANIFEST.provider, query: query, items: items };
        }
      } catch (_e) { /* fall through */ }
    }
    return {
      provider: MANIFEST.provider,
      query: query,
      delegated_to_host: true,
      route: MANIFEST.host_route,
      items: [],
    };
  }

  function resolveStream(input) {
    var tid = String((input && (input.track_id || input.id)) || '').trim();
    if (!tid) return null;
    return {
      provider: MANIFEST.provider,
      track_id: tid,
      delegated_to_host: true,
      range_stream: true,
      route: '/api/v1/playback/stream?source=soundcloud&track_id=' + encodeURIComponent(tid),
    };
  }

  function status() {
    return { ok: true, id: MANIFEST.id, provider: MANIFEST.provider, version: MANIFEST.version };
  }

  var ext = {
    manifest: MANIFEST,
    describe: function () { return MANIFEST; },
    search: search,
    resolveStream: resolveStream,
    status: status,
  };

  if (typeof global.mediahub !== 'undefined' && typeof global.mediahub.provide === 'function') {
    global.mediahub.provide('search', function (q) { return search(q, global.mediahub); });
    global.mediahub.provide('audio-source', function (t) { return resolveStream(t, global.mediahub); });
    global.mediahub.provide('status', status);
  }
  global.extension = ext;
  if (typeof module !== 'undefined' && module && module.exports) {
    module.exports = ext;
  }
  return JSON.stringify(MANIFEST);
})(typeof globalThis !== 'undefined' ? globalThis : this);
