/* Smart Home Launcher — Pixel 10 Pro (M3 Expressive) Simulator */
(function (global) {
  'use strict';

  function el(tag, attrs, children) {
    var node = document.createElement(tag);
    Object.entries(attrs || {}).forEach(function (pair) {
      var k = pair[0];
      var v = pair[1];
      if (k === 'className') node.className = v;
      else if (k === 'onClick') node.addEventListener('click', v);
      else if (v !== undefined && v !== null) node.setAttribute(k, String(v));
    });
    (children || []).forEach(function (c) {
      if (c === null || c === undefined) return;
      node.appendChild(typeof c === 'string' ? document.createTextNode(c) : c);
    });
    return node;
  }

  function createPhoneSimulator(mount, data, state, openCastDialog) {
    var playing = true;
    var trackIdx = 0;
    var tracks = [
      { title: 'Midnight Skyline', artist: 'Synthetic Synthwave', provider: 'Spotify Demo' },
      { title: 'Glass Horizon', artist: 'Cinema Ambient Trio', provider: 'Jellyfin Demo' },
      { title: 'Lo-Fi Living Room', artist: 'Open Sound Stream', provider: 'Radio Demo' },
    ];
    var videoTierIdx = 0;
    var tiers = (data.videoTiers || []).length
      ? data.videoTiers.map(function (t) { return t.tier; })
      : ['Tier 1: SmartTube', 'Tier 2: Morphe YouTube', 'Tier 3: ReVanced YouTube', 'Tier 4: Official YouTube'];

    function render() {
      var track = tracks[trackIdx];
      mount.replaceChildren();

      var haGrid = el('div', { className: 'ha-grid' },
        (state.haEntities || []).slice(0, 6).map(function (ent) {
          return el('button', {
            type: 'button',
            className: 'ha-tile',
            'aria-pressed': ent.on ? 'true' : 'false',
            onClick: function () { ent.on = !ent.on; state.save(); render(); },
          }, [
            el('strong', {}, [ent.name]),
            el('span', {}, [(ent.on ? 'ON' : 'OFF') + ' · ' + ent.detail]),
          ]);
        })
      );

      var phoneFrame = el('div', { className: 'phone-frame' }, [
        el('div', { className: 'phone-card' }, [
          el('h2', {}, ['Pixel 10 Pro · Home Assistant Quick Tiles']),
          el('p', { className: 'studio-sub', style: 'margin-bottom:0.55rem;' }, ['Gemini @AppFunction bridge · v11 OKLCH tokens']),
          haGrid,
        ]),
        el('div', { className: 'phone-card' }, [
          el('h2', {}, ['Native Music Hub · Now Playing']),
          el('p', { className: 'studio-sub' }, [track.title + ' — ' + track.artist + ' (' + track.provider + ')']),
          el('div', { className: 'row-actions', style: 'margin-top:0.65rem;' }, [
            el('button', {
              type: 'button',
              className: 'studio-btn-primary',
              onClick: function () { playing = !playing; render(); },
            }, [playing ? 'Pause' : 'Play']),
            el('button', {
              type: 'button',
              className: 'studio-btn-ghost',
              onClick: function () { trackIdx = (trackIdx + 1) % tracks.length; render(); },
            }, ['Next Track']),
            el('button', {
              type: 'button',
              className: 'studio-btn-ghost',
              onClick: openCastDialog,
            }, ['Cast to TV']),
          ]),
        ]),
        el('div', { className: 'phone-card' }, [
          el('h2', {}, ['4-Tier Video Bridge & Cast']),
          el('p', { className: 'studio-sub' }, ['Active Priority: ' + tiers[videoTierIdx]]),
          el('p', { className: 'studio-sub' }, ['Paired TV: ' + (state.castPaired ? 'Living Room TV (AES-256-GCM)' : 'Not paired yet')]),
          el('div', { className: 'row-actions', style: 'margin-top:0.65rem;' }, [
            el('button', {
              type: 'button',
              className: 'studio-btn-ghost',
              onClick: function () { videoTierIdx = (videoTierIdx + 1) % tiers.length; render(); },
            }, ['Cycle Tier']),
            el('button', {
              type: 'button',
              className: 'studio-btn-primary',
              onClick: openCastDialog,
            }, ['Pair Cast (6-Digit)']),
          ]),
        ]),
      ]);

      var sideCards = el('div', { style: 'display:grid;gap:1rem;' }, [
        el('div', { className: 'phone-card' }, [
          el('h3', {}, ['Core-6 Virtual Apps']),
          el('ul', { style: 'margin:0;padding-left:1.1rem;color:var(--muted);font-size:0.86rem;line-height:1.65;' },
            (data.coreSix || []).map(function (v) {
              return el('li', {}, [el('strong', { style: 'color:var(--text);' }, [v.name + ': ']), v.summary]);
            })
          ),
        ]),
        el('div', { className: 'phone-card' }, [
          el('h3', {}, ['Built-In Plugins & Audio']),
          el('p', { className: 'studio-sub' }, ['Music providers: ' + (data.musicProviders || []).join(' · ')]),
          el('p', { className: 'studio-sub', style: 'margin-top:0.4rem;' }, [
            'Official plugins: ' + (data.plugins || []).map(function (p) { return p.name + ' (v' + p.version + ')'; }).join(', '),
          ]),
        ]),
      ]);

      mount.appendChild(el('div', { className: 'phone-layout' }, [phoneFrame, sideCards]));
    }

    render();
    return { refresh: render };
  }

  global.createPhoneSimulator = createPhoneSimulator;
})(window);
