// SPDX-License-Identifier: GPL-3.0-only
// First-party QuickJS audio extension: Spotify Audio Source (compatible with media-core & Media Hub).
(function (global) {
  'use strict';

  var MANIFEST = Object.freeze({
    id: 'spotify-bridge',
    provider: 'spotify',
    version: '1.0.0',
    api_version: 1,
    capabilities: ['search', 'playlists', 'liked', 'lyrics'],
    host_route: '/api/v1/search?source=spotify',
  });

  function _hostApi(apiArg) {
    return apiArg || (typeof global.mediahub !== 'undefined' ? global.mediahub : null);
  }

  function _normalizeTrack(item) {
    var artists = Array.isArray(item.artists)
      ? item.artists.map(function (a) { return (a && a.name) || String(a || ''); }).filter(Boolean).join(', ')
      : String(item.artist || '');
    var images = item.album && Array.isArray(item.album.images) ? item.album.images : [];
    return {
      id: String(item.id || item.uri || ''),
      title: String(item.name || item.title || ''),
      artist: artists,
      album: item.album && item.album.name ? String(item.album.name) : String(item.album || ''),
      duration_s: item.duration_ms ? Math.round(Number(item.duration_ms) / 1000) : Number(item.duration_s || 0),
      artwork: images.length ? String(images[0].url || '') : String(item.artwork || ''),
      provider: MANIFEST.provider,
      type: 'track',
    };
  }

  function search(input, apiArg) {
    var api = _hostApi(apiArg);
    var query = String((input && input.query) || '').trim();
    var limit = Math.max(1, Math.min(50, Number((input && input.limit) || 20)));
    if (!query) {
      return { provider: MANIFEST.provider, query: '', items: [] };
    }
    if (api && api.storage && typeof api.storage.set === 'function') {
      try { api.storage.set('last_query', query); } catch (_e) { /* storage optional */ }
    }
    if (api && api.spotify && api.spotify.search && typeof api.spotify.search.tracks === 'function') {
      try {
        var raw = api.spotify.search.tracks(query, limit);
        var list = (raw && raw.tracks && raw.tracks.items) || (raw && raw.items) || [];
        if (Array.isArray(list) && list.length) {
          return { provider: MANIFEST.provider, query: query, items: list.map(_normalizeTrack) };
        }
      } catch (_e) { /* fall through to host delegation */ }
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
      quality: String((input && input.quality) || 'auto'),
      delegated_to_host: true,
      route: '/api/v1/playback/stream?source=spotify&track_id=' + encodeURIComponent(tid),
    };
  }

  function home(input, apiArg) {
    var api = _hostApi(apiArg);
    var last = '';
    if (api && api.storage && typeof api.storage.get === 'function') {
      try { last = String(api.storage.get('last_query') || ''); } catch (_e) { last = ''; }
    }
    return {
      id: 'spotify-home',
      title: 'Spotify Bridge',
      provider: MANIFEST.provider,
      last_query: last,
      items: [],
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
    home: home,
    status: status,
  };

  if (typeof global.mediahub !== 'undefined' && typeof global.mediahub.provide === 'function') {
    global.mediahub.provide('search', function (q) { return search(q, global.mediahub); });
    global.mediahub.provide('audio-source', function (t) { return resolveStream(t, global.mediahub); });
    global.mediahub.provide('home', function (p) { return home(p, global.mediahub); });
    global.mediahub.provide('status', status);
  }
  global.extension = ext;
  if (typeof module !== 'undefined' && module && module.exports) {
    module.exports = ext;
  }
  return JSON.stringify(MANIFEST);
})(typeof globalThis !== 'undefined' ? globalThis : this);
