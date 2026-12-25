// SPDX-License-Identifier: GPL-3.0-only
// First-party QuickJS audio extension: YouTube Music Source (compatible with media-core & Media Hub).
(function (global) {
  'use strict';

  var DEFAULT_INSTANCE = 'https://pipedapi.kavin.rocks';
  var MANIFEST = Object.freeze({
    id: 'youtube-music-bridge',
    provider: 'youtube_music',
    version: '1.0.0',
    api_version: 1,
    capabilities: ['search', 'playlists', 'radio', 'sponsorblock'],
    host_route: '/api/v1/search?source=youtube_music',
  });

  function _hostApi(apiArg) {
    return apiArg || (typeof global.mediahub !== 'undefined' ? global.mediahub : null);
  }

  function _instanceBase(api) {
    if (api && api.settings && typeof api.settings.get === 'function') {
      try {
        var configured = String(api.settings.get('instance_url') || '').trim();
        if (configured && configured.indexOf('https://') === 0) {
          return configured.replace(/\/+$/, '');
        }
      } catch (_e) { /* use default */ }
    }
    return DEFAULT_INSTANCE;
  }

  function _extractVideoId(raw) {
    var s = String(raw || '').trim();
    var m = s.match(/(?:v=|\/watch\?v=|youtu\.be\/)([A-Za-z0-9_-]{11})/);
    return m ? m[1] : s;
  }

  function search(input, apiArg) {
    var api = _hostApi(apiArg);
    var query = String((input && input.query) || '').trim();
    var limit = Math.max(1, Math.min(30, Number((input && input.limit) || 20)));
    if (!query) return { provider: MANIFEST.provider, query: '', items: [] };
    if (api && api.storage && typeof api.storage.set === 'function') {
      try { api.storage.set('last_query', query); } catch (_e) { /* optional */ }
    }
    if (api && api.http && typeof api.http.get === 'function') {
      try {
        var url = _instanceBase(api) + '/search?q=' + encodeURIComponent(query) + '&filter=music_songs';
        var resp = api.http.get(url);
        if (resp && Number(resp.status) >= 200 && Number(resp.status) < 300) {
          var data = typeof resp.json === 'function' ? resp.json() : JSON.parse(resp.body || '{}');
          var rawItems = (data && data.items) || [];
          var mapped = rawItems.slice(0, limit).map(function (it) {
            return {
              id: _extractVideoId(it.url || it.id),
              title: String(it.title || ''),
              artist: String(it.uploaderName || it.uploader || ''),
              duration_s: Number(it.duration || 0),
              artwork: String(it.thumbnail || ''),
              provider: MANIFEST.provider,
              type: 'track',
            };
          }).filter(function (it) { return Boolean(it.id && it.title); });
          return { provider: MANIFEST.provider, query: query, items: mapped };
        }
      } catch (_e) { /* fall back to host delegation */ }
    }
    return {
      provider: MANIFEST.provider,
      query: query,
      delegated_to_host: true,
      route: MANIFEST.host_route,
      items: [],
    };
  }

  function resolveStream(input, apiArg) {
    var api = _hostApi(apiArg);
    var vid = _extractVideoId((input && (input.track_id || input.video_id || input.id)) || '');
    if (!vid) return null;
    if (api && api.http && typeof api.http.get === 'function') {
      try {
        var resp = api.http.get(_instanceBase(api) + '/streams/' + encodeURIComponent(vid));
        if (resp && Number(resp.status) >= 200 && Number(resp.status) < 300) {
          var data = typeof resp.json === 'function' ? resp.json() : JSON.parse(resp.body || '{}');
          var streams = (data && data.audioStreams) || [];
          if (Array.isArray(streams) && streams.length) {
            streams.sort(function (a, b) { return Number(b.bitrate || 0) - Number(a.bitrate || 0); });
            var best = streams[0];
            if (best && best.url) {
              return {
                provider: MANIFEST.provider,
                track_id: vid,
                url: String(best.url),
                codec: String(best.codec || 'opus').toLowerCase(),
                bitrate: Math.round(Number(best.bitrate || 160000) / 1000),
                quality: String(best.quality || 'auto'),
                sponsorblock: true,
              };
            }
          }
        }
      } catch (_e) { /* fall back */ }
    }
    return {
      provider: MANIFEST.provider,
      track_id: vid,
      delegated_to_host: true,
      sponsorblock: true,
      route: '/api/v1/playback/stream?source=youtube_music&track_id=' + encodeURIComponent(vid),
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
