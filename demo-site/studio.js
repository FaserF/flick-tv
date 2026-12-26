/* Smart Home Launcher — Multi-Device Demo Studio Controller */
(function () {
  'use strict';

  var STATE_KEY = 'shl_demo_studio_state_v1';

  function loadData() {
    if (window.__FASERF_DEMO_CONFIG__ && window.__FASERF_DEMO_CONFIG__.launcherData) {
      return Promise.resolve(window.__FASERF_DEMO_CONFIG__.launcherData);
    }
    return fetch('./demo-data.json').then(function (r) {
      if (!r.ok) throw new Error('demo-data.json HTTP ' + r.status);
      return r.json();
    });
  }

  function makeState(data) {
    var saved = null;
    try {
      var raw = sessionStorage.getItem(STATE_KEY);
      if (raw) saved = JSON.parse(raw);
    } catch (_) { /* ignore storage errors */ }

    var state = {
      haEntities: (saved && Array.isArray(saved.haEntities))
        ? saved.haEntities
        : JSON.parse(JSON.stringify(data.haEntities || [])),
      castPaired: Boolean(saved && saved.castPaired),
      save: function () {
        try {
          sessionStorage.setItem(STATE_KEY, JSON.stringify({
            haEntities: state.haEntities,
            castPaired: state.castPaired,
          }));
        } catch (_) { /* ignore */ }
      },
    };
    return state;
  }

  function randomCode() {
    var a = String(100 + Math.floor(Math.random() * 900));
    var b = String(100 + Math.floor(Math.random() * 900));
    return a + ' ' + b;
  }

  document.addEventListener('DOMContentLoaded', function () {
    loadData().then(function (data) {
      var state = makeState(data);
      var tvMount = document.getElementById('tv-mount');
      var phoneMount = document.getElementById('phone-mount');
      var dialog = document.getElementById('cast-dialog');
      var codeEl = document.getElementById('cast-code');
      var iframe = document.getElementById('web-hub-iframe');
      var activeTab = 'tv';

      var phoneSim = null;
      var openCastDialog = function () {
        if (!dialog) return;
        codeEl.textContent = randomCode();
        if (typeof dialog.showModal === 'function') dialog.showModal();
        else dialog.setAttribute('open', 'open');
      };

      var tvSim = window.createTvSimulator(tvMount, data, state);
      phoneSim = window.createPhoneSimulator(phoneMount, data, state, openCastDialog);

      window.__FASERF_DEMO_RESET__ = function () {
        try { sessionStorage.removeItem(STATE_KEY); } catch (_) { /* ignore */ }
        location.reload();
      };

      if (document.getElementById('cast-regen-btn')) {
        document.getElementById('cast-regen-btn').addEventListener('click', function () {
          codeEl.textContent = randomCode();
        });
      }
      if (document.getElementById('cast-confirm-btn')) {
        document.getElementById('cast-confirm-btn').addEventListener('click', function () {
          state.castPaired = true;
          state.save();
          phoneSim.refresh();
          if (typeof dialog.close === 'function') dialog.close();
        });
      }
      if (document.getElementById('cast-close-btn')) {
        document.getElementById('cast-close-btn').addEventListener('click', function () {
          if (typeof dialog.close === 'function') dialog.close();
        });
      }

      var tabMap = [
        { id: 'tv', btn: document.getElementById('tab-tv'), panel: document.getElementById('panel-tv') },
        { id: 'phone', btn: document.getElementById('tab-phone'), panel: document.getElementById('panel-phone') },
        { id: 'web', btn: document.getElementById('tab-web'), panel: document.getElementById('panel-web') },
      ];

      function selectTab(nextId, moveFocus) {
        activeTab = nextId;
        tabMap.forEach(function (t) {
          var on = t.id === nextId;
          t.btn.setAttribute('aria-selected', on ? 'true' : 'false');
          t.btn.setAttribute('tabindex', on ? '0' : '-1');
          t.panel.hidden = !on;
          if (on && moveFocus) t.btn.focus();
        });
        if (nextId === 'web' && iframe && !iframe.getAttribute('src')) {
          iframe.setAttribute('src', iframe.getAttribute('data-src'));
        }
        if (nextId === 'tv') tvSim.refresh();
        if (nextId === 'phone') phoneSim.refresh();
      }

      tabMap.forEach(function (t, idx) {
        t.btn.setAttribute('tabindex', t.id === activeTab ? '0' : '-1');
        t.btn.addEventListener('click', function () { selectTab(t.id, false); });
        t.btn.addEventListener('keydown', function (ev) {
          var nextIdx = -1;
          if (ev.key === 'ArrowRight') nextIdx = (idx + 1) % tabMap.length;
          else if (ev.key === 'ArrowLeft') nextIdx = (idx - 1 + tabMap.length) % tabMap.length;
          else if (ev.key === 'Home') nextIdx = 0;
          else if (ev.key === 'End') nextIdx = tabMap.length - 1;
          if (nextIdx >= 0) {
            ev.preventDefault();
            ev.stopPropagation();
            selectTab(tabMap[nextIdx].id, true);
          }
        });
      });

      document.addEventListener('keydown', function (ev) {
        if (activeTab !== 'tv') return;
        if (dialog && dialog.open) return;
        if (ev.target && typeof ev.target.closest === 'function' && ev.target.closest('[role="tablist"]')) return;
        if (['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Enter', 'Escape'].includes(ev.key)) {
          var tag = (ev.target && ev.target.tagName) || '';
          if (ev.key === 'Enter' && (tag === 'BUTTON' || tag === 'A')) return;
          if (ev.key.startsWith('Arrow')) ev.preventDefault();
          tvSim.handleKey(ev.key);
        }
      });
    }).catch(function (err) {
      var tvMount = document.getElementById('tv-mount');
      if (tvMount) tvMount.textContent = 'Demo data unavailable: ' + err.message;
    });
  });
})();
