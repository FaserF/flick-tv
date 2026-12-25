// SPDX-License-Identifier: GPL-3.0-only
// First-party QuickJS audio extension: Internet Radio Bridge (compatible with media-core & Media Hub).
(function (global) {
  'use strict';

  var RADIO_API = 'https://de1.api.radio-browser.info/json';
  var MANIFEST = Object.freeze({
    id: 'radio-browser-bridge',
    provider: 'radio',
    version: '1.0.0',
    api_version: 1,
    capabilities: ['live-radio', 'search', 'favorites'],
    host_route: '/api/v1/radio/search',
  });

  function _hostApi(apiArg) {
    return apiArg || (typeof global.mediahub !== 'undefined' ? global.mediahub : null);
  }

  function _isHttps(url) {
    return typeof url === 'string' && url.trim().toLowerCase().indexOf('https://') === 0;
  }

  function _mapStation(st) {
    var streamUrl = String(st.url_resolved || st.url || '').trim();
    if (!_isHttps(streamUrl)) return null;
    return {
      id: String(st.stationuuid || streamUrl),
      title: String(st.name || 'Live Radio').trim(),
      artist: String(st.country || st.tags || 'Internet Radio').trim(),
      url: streamUrl,
      artwork: _isHttps(st.favicon) ? String(st.favicon).trim() : '',
      bitrate: Number(st.bitrate || 128),
      codec: String(st.codec || 'MP3').toUpperCase(),
      provider: MANIFEST.provider,
      type: 'radio',
    };
  }

  function search(input, apiArg) {
    var api = _hostApi(apiArg);
    var query = String((input && input.query) || '').trim();
    var limit = Math.max(1, Math.min(30, Number((input && input.limit) || 15)));
    if (api && api.storage && query && typeof api.storage.set === 'function') {
      try { api.storage.set('last_query', query); } catch (_e) { /* optional */ }
    }
    if (api && api.http && typeof api.http.get === 'function') {
      try {
        var path = query
          ? RADIO_API + '/stations/search?name=' + encodeURIComponent(query) + '&limit=' + limit + '&hidebroken=true&order=votes&reverse=true'
          : RADIO_API + '/stations/topvote/' + limit;
        var resp = api.http.get(path);
        if (resp && Number(resp.status) >= 200 && Number(resp.status) < 300) {
          var arr = typeof resp.json === 'function' ? resp.json() : JSON.parse(resp.body || '[]');
          if (Array.isArray(arr)) {
            var items = arr.map(_mapStation).filter(Boolean);
            return { provider: MANIFEST.provider, query: query, items: items };
          }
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
    var streamUrl = String((input && (input.url || input.stream_url)) || '').trim();
    if (_isHttps(streamUrl)) {
      return {
        provider: MANIFEST.provider,
        url: streamUrl,
        codec: String((input && input.codec) || 'mp3').toLowerCase(),
        bitrate: Number((input && input.bitrate) || 128),
        quality: 'live',
      };
    }
    return null;
  }

  function favorites(_input, apiArg) {
    var api = _hostApi(apiArg);
    var saved = [];
    if (api && api.storage && typeof api.storage.get === 'function') {
      try {
        var raw = api.storage.get('favorites');
        if (Array.isArray(raw)) saved = raw;
      } catch (_e) { saved = []; }
    }
    return { provider: MANIFEST.provider, items: saved };
  }

  function status() {
    return { ok: true, id: MANIFEST.id, provider: MANIFEST.provider, version: MANIFEST.version };
  }

  var ext = {
    manifest: MANIFEST,
    describe: function () { return MANIFEST; },
    search: search,
    resolveStream: resolveStream,
    favorites: favorites,
    status: status,
  };

  if (typeof global.mediahub !== 'undefined' && typeof global.mediahub.provide === 'function') {
    global.mediahub.provide('search', function (q) { return search(q, global.mediahub); });
    global.mediahub.provide('audio-source', function (t) { return resolveStream(t, global.mediahub); });
    global.mediahub.provide('home', function () { return search({ query: '', limit: 12 }, global.mediahub); });
    global.mediahub.provide('status', status);
  }
  global.extension = ext;
  if (typeof module !== 'undefined' && module && module.exports) {
    module.exports = ext;
  }
  return JSON.stringify(MANIFEST);
})(typeof globalThis !== 'undefined' ? globalThis : this);
