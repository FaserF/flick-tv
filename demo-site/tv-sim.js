/* Smart Home Launcher — Google TV 16 (10-ft D-Pad) Simulator */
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

  function createTvSimulator(mount, data, state) {
    var tabIndex = 0;
    var tileIndex = 0;
    var focusZone = 'tiles'; // 'tabs' | 'tiles'
    var activePreset = 'default';
    var presets = (data.presets || []).length
      ? data.presets
      : [
          { id: 'minimal_standalone', label: 'Minimal Standalone', summary: 'Core controls & PWA Host only.' },
          { id: 'default', label: 'Default', summary: 'Media & Smart Home ready; opt-in plugins off.' },
          { id: 'faserf_default', label: 'faserf_default', summary: 'Full ecosystem with all 4 opt-in plugins.' },
        ];
    var statusText = 'Use Arrow keys + Enter/Esc or click tiles to navigate the 10-ft D-Pad UI.';
    var tabs = data.tvTabs || ['For you', 'Movies & TV', 'Home Assistant', 'Hermes AI', 'Apps'];

    function pluginEnabledInPreset(p) {
      if (p.coreProtected) return true;
      if (p.presetDefaults && typeof p.presetDefaults[activePreset] === 'boolean') {
        return p.presetDefaults[activePreset];
      }
      return p.availability !== 'opt_in';
    }

    function getItemsForTab(idx) {
      var tab = tabs[idx];
      if (tab === 'Home Assistant') {
        return (state.haEntities || []).map(function (ent) {
          return {
            tag: ent.room + ' · ' + ent.domain,
            name: ent.name,
            meta: ent.on ? 'ON · ' + ent.detail : 'OFF · ' + ent.detail,
            action: function () {
              ent.on = !ent.on;
              state.save();
              statusText = ent.name + ' toggled ' + (ent.on ? 'ON' : 'OFF') + ' (synthetic MQTT state).';
              render();
            },
          };
        });
      }
      if (tab === 'Movies & TV') {
        return (data.cinemaHighlights || []).map(function (c) {
          return {
            tag: 'Cinema libmpv',
            name: c.label,
            meta: c.value,
            action: function () {
              statusText = 'Cinema setting: ' + c.label + ' = ' + c.value + ' (isolated :player process).';
              render();
            },
          };
        });
      }
      if (tab === 'Hermes AI') {
        return (data.plugins || []).map(function (p) {
          var enabled = pluginEnabledInPreset(p);
          var badge = p.coreProtected ? 'CORE OS' : (p.availability === 'opt_in' ? 'OPT-IN' : (p.slug === 'pwa-apps' ? 'PWA HOST' : 'DEFAULT-ON'));
          return {
            tag: badge + ' · ' + (p.kind || 'plugin') + (enabled ? '' : ' · Grayed'),
            name: p.name,
            meta: 'v' + p.version + (enabled ? ' · Active in ' + activePreset : ' · Disabled in ' + activePreset),
            grayed: !enabled,
            action: function () {
              statusText = p.name + ' [' + badge + '] (' + p.engine + '): ' + (enabled ? p.description : 'Grayed out in ' + activePreset + ' standalone preset; enable in Store or switch to faserf_default.');
              render();
            },
          };
        });
      }
      if (tab === 'Apps') {
        return (data.coreSix || []).map(function (v) {
          return {
            tag: 'Core-6 Virtual App',
            name: v.name,
            meta: v.deepLink,
            action: function () {
              statusText = 'Launched ' + v.name + ' (' + v.deepLink + ') — ' + v.summary;
              render();
            },
          };
        });
      }
      return (data.slots || []).map(function (s) {
        return {
          tag: 'Slot ' + s.slot + (s.virtual ? ' · Virtual' : ''),
          name: s.name,
          meta: s.fallbacks && s.fallbacks.length ? 'Fallback: ' + s.fallbacks.slice(0, 2).join(', ') : 'Primary dock app',
          action: function () {
            statusText = 'Focused Slot ' + s.slot + ': ' + s.name + ' (' + s.primary + ').';
            render();
          },
        };
      });
    }

    function move(dir) {
      var items = getItemsForTab(tabIndex);
      if (dir === 'left') {
        if (focusZone === 'tabs') tabIndex = (tabIndex - 1 + tabs.length) % tabs.length;
        else tileIndex = (tileIndex - 1 + items.length) % Math.max(1, items.length);
      } else if (dir === 'right') {
        if (focusZone === 'tabs') tabIndex = (tabIndex + 1) % tabs.length;
        else tileIndex = (tileIndex + 1) % Math.max(1, items.length);
      } else if (dir === 'up') {
        focusZone = 'tabs';
      } else if (dir === 'down') {
        focusZone = 'tiles';
      } else if (dir === 'enter') {
        if (focusZone === 'tabs') {
          focusZone = 'tiles';
          tileIndex = 0;
        } else if (items[tileIndex]) {
          items[tileIndex].action();
          return;
        }
      } else if (dir === 'esc') {
        focusZone = 'tabs';
        statusText = 'Back pressed — focus returned to TV tab bar.';
      }
      render();
    }

    function render() {
      var items = getItemsForTab(tabIndex);
      if (tileIndex >= items.length) tileIndex = 0;
      mount.replaceChildren();

      var tabRow = el('div', { className: 'tv-tabs', role: 'tablist', 'aria-label': 'TV Navigation Tabs' },
        tabs.map(function (t, i) {
          var cls = 'tv-tab' + (i === tabIndex ? ' is-active' : '') + (focusZone === 'tabs' && i === tabIndex ? ' is-focused' : '');
          return el('button', {
            type: 'button',
            role: 'tab',
            'aria-selected': i === tabIndex ? 'true' : 'false',
            className: cls,
            onClick: function () { tabIndex = i; tileIndex = 0; focusZone = 'tiles'; statusText = 'Switched to TV tab: ' + t; render(); },
          }, [t]);
        })
      );

      var grid = el('div', { className: 'tv-grid' },
        items.map(function (item, idx) {
          var cls = 'tv-tile' + (focusZone === 'tiles' && idx === tileIndex ? ' is-focused' : '');
          return el('button', {
            type: 'button',
            className: cls,
            style: item.grayed ? 'opacity:0.5;border-style:dashed;' : undefined,
            onClick: function () { focusZone = 'tiles'; tileIndex = idx; item.action(); },
          }, [
            el('span', { className: 'tv-tile__tag' }, [item.tag]),
            el('span', { className: 'tv-tile__name' }, [item.name]),
            el('span', { className: 'tv-tile__meta' }, [item.meta]),
          ]);
        })
      );

      var presetBar = el('div', { className: 'dpad-btns', style: 'margin-bottom:0.6rem;flex-wrap:wrap;' },
        presets.map(function (pr) {
          return el('button', {
            type: 'button',
            className: pr.id === activePreset ? 'studio-btn-primary' : 'studio-btn-ghost',
            onClick: function () {
              activePreset = pr.id;
              statusText = 'Preset switched to ' + pr.label + ' — ' + pr.summary;
              render();
            },
          }, [pr.label]);
        })
      );

      var dpad = el('div', { className: 'tv-dpad-bar' }, [
        el('span', {}, ['D-Pad Remote: Arrows move · Enter selects · Esc backs out']),
        el('div', { className: 'dpad-btns' }, [
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('left'); } }, ['Left']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('up'); } }, ['Up']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('down'); } }, ['Down']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('right'); } }, ['Right']),
          el('button', { type: 'button', className: 'studio-btn-primary', onClick: function () { move('enter'); } }, ['OK / Enter']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('esc'); } }, ['Back']),
        ]),
      ]);

      mount.appendChild(el('div', { className: 'tv-shell' }, [
        el('div', { className: 'tv-topbar' }, [tabRow, el('span', { className: 'tv-clock' }, ['Google TV 16 · ' + (data.plugins || []).length + '-Plugin Mini-OS · ' + activePreset])]),
        presetBar,
        grid,
        el('div', { className: 'tv-status', role: 'status' }, [statusText]),
        dpad,
      ]));
    }

    render();
    return {
      handleKey: function (key) {
        if (key === 'ArrowLeft') move('left');
        else if (key === 'ArrowRight') move('right');
        else if (key === 'ArrowUp') move('up');
        else if (key === 'ArrowDown') move('down');
        else if (key === 'Enter') move('enter');
        else if (key === 'Escape') move('esc');
      },
      refresh: render,
    };
  }

  global.createTvSimulator = createTvSimulator;
})(window);
