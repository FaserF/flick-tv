// SPDX-License-Identifier: GPL-3.0-only
// Reference example: Custom Media Connector (schema v2.0)
var LIBRARY = [
  { id: 'doc-1', title: 'Open Cinema Short', type: 'movie', year: 2026 },
  { id: 'doc-2', title: 'Home Tech Showcase', type: 'episode', year: 2026 }
];

function onMediaBrowse(folderId) {
  return { folderId: String(folderId || 'root'), items: LIBRARY };
}

function onMediaResolveStream(itemId) {
  var id = String(itemId || 'doc-1');
  return {
    itemId: id,
    url: 'https://example.org/media/' + encodeURIComponent(id) + '.m3u8',
    mimeType: 'application/x-mpegURL'
  };
}

function onSearch(query) {
  var q = String(query || '').toLowerCase();
  return LIBRARY.filter(function (item) {
    return !q || item.title.toLowerCase().indexOf(q) >= 0;
  });
}
