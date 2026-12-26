// SPDX-License-Identifier: GPL-3.0-only
// Reference example: Custom Audio Provider (schema v2.0)
var CATALOG = [
  { id: 'ambient-1', title: 'Dawn Drift', artist: 'Open Soundscapes', duration_s: 214 },
  { id: 'ambient-2', title: 'Rain on Glass', artist: 'Open Soundscapes', duration_s: 360 }
];

function onAudioSearch(query) {
  var q = String(query || '').toLowerCase();
  return CATALOG.filter(function (item) {
    return !q || item.title.toLowerCase().indexOf(q) >= 0 || item.artist.toLowerCase().indexOf(q) >= 0;
  });
}

function onAudioResolveStream(trackId) {
  var id = String(trackId || 'ambient-1');
  return {
    trackId: id,
    url: 'https://example.org/audio/' + encodeURIComponent(id) + '.mp3',
    mimeType: 'audio/mpeg',
    quality: '320kbps'
  };
}
