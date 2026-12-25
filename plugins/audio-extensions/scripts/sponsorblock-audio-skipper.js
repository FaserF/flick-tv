// SPDX-License-Identifier: GPL-3.0-only
// First-party QuickJS audio extension: SponsorBlock Audio Skipper (compatible with media-core & Media Hub).
(function (global) {
  'use strict';

  var DEFAULT_CATEGORIES = Object.freeze([
    'sponsor',
    'intro',
    'outro',
    'music_offtopic',
    'selfpromo',
    'interaction',
  ]);
  var MANIFEST = Object.freeze({
    id: 'sponsorblock-audio-skipper',
    provider: 'sponsorblock',
    version: '1.0.0',
    api_version: 1,
    capabilities: ['skip-segments'],
    host_route: '/api/v1/video/sponsorblock',
  });

  function _hostApi(apiArg) {
    return apiArg || (typeof global.mediahub !== 'undefined' ? global.mediahub : null);
  }

  function _getCategories(api) {
    if (api && api.storage && typeof api.storage.get === 'function') {
      try {
        var saved = api.storage.get('categories');
        if (Array.isArray(saved) && saved.length) return saved;
      } catch (_e) { /* default */ }
    }
    return Array.prototype.slice.call(DEFAULT_CATEGORIES);
  }

  function skipSegments(input, apiArg) {
    var api = _hostApi(apiArg);
    var videoId = String((input && (input.video_id || input.id)) || '').trim();
    var categories = _getCategories(api);
    if (!videoId) {
      return { provider: MANIFEST.provider, video_id: '', categories: categories, segments: [] };
    }
    if (api && api.http && typeof api.http.get === 'function') {
      try {
        var catsJson = JSON.stringify(categories);
        var url = 'https://sponsor.ajay.app/api/skipSegments?videoID=' + encodeURIComponent(videoId) + '&categories=' + encodeURIComponent(catsJson);
        var resp = api.http.get(url);
        if (resp && Number(resp.status) >= 200 && Number(resp.status) < 300) {
          var raw = typeof resp.json === 'function' ? resp.json() : JSON.parse(resp.body || '[]');
          if (Array.isArray(raw)) {
            var segs = raw.map(function (s) {
              var pair = Array.isArray(s.segment) ? s.segment : [0, 0];
              return {
                start_ms: Math.round(Number(pair[0] || 0) * 1000),
                end_ms: Math.round(Number(pair[1] || 0) * 1000),
                category: String(s.category || 'music_offtopic'),
                action: String(s.actionType || 'skip'),
              };
            }).filter(function (s) { return s.end_ms > s.start_ms; });
            return { provider: MANIFEST.provider, video_id: videoId, categories: categories, segments: segs };
          }
        }
      } catch (_e) { /* fall through */ }
    }
    return {
      provider: MANIFEST.provider,
      video_id: videoId,
      categories: categories,
      delegated_to_host: true,
      route: MANIFEST.host_route + '?id=' + encodeURIComponent(videoId),
      segments: [],
    };
  }

  function status() {
    return { ok: true, id: MANIFEST.id, provider: MANIFEST.provider, version: MANIFEST.version };
  }

  var ext = {
    manifest: MANIFEST,
    describe: function () { return MANIFEST; },
    skipSegments: skipSegments,
    status: status,
  };

  if (typeof global.mediahub !== 'undefined' && typeof global.mediahub.provide === 'function') {
    global.mediahub.provide('skip-segments', function (p) { return skipSegments(p, global.mediahub); });
    global.mediahub.provide('trackinfo', function (p) { return skipSegments(p, global.mediahub); });
    global.mediahub.provide('status', status);
  }
  global.extension = ext;
  if (typeof module !== 'undefined' && module && module.exports) {
    module.exports = ext;
  }
  return JSON.stringify(MANIFEST);
})(typeof globalThis !== 'undefined' ? globalThis : this);
