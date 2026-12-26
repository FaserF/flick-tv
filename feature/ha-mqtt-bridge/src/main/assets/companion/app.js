(() => {
  const $ = (s) => document.querySelector(s);
  const $$ = (s) => Array.from(document.querySelectorAll(s));
  const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  let token = localStorage.getItem('tv_companion_token') || '';
  let ws = null;
  let curDir = 'Download';
  let dnsOn = false;

  const api = async (path, opts = {}) => {
    const headers = Object.assign({ 'Authorization': `Bearer ${token}` }, opts.headers || {});
    if (opts.json) {
      headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(opts.json);
    }
    const r = await fetch(path, Object.assign({}, opts, { headers }));
    if (r.status === 401) { token = ''; localStorage.removeItem('tv_companion_token'); showPair(); throw new Error('Unauthorized'); }
    return r.json();
  };

  const showPair = (msg) => {
    $('#pair-overlay').classList.remove('hidden');
    if (msg) $('#pair-status').textContent = msg;
  };
  const hidePair = () => $('#pair-overlay').classList.add('hidden');

  const pair = async (cred) => {
    try {
      const r = await fetch('/api/v1/pair', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ pin: cred, secret: cred, device_name: navigator.userAgent.slice(0, 32) }),
      });
      const data = await r.json();
      if (!data.ok) { showPair(data.error || 'Pairing failed'); return; }
      token = data.token;
      localStorage.setItem('tv_companion_token', token);
      hidePair();
      connectWs();
      loadVitals();
    } catch (e) { showPair('Connection error'); }
  };

  const sendWsOrHttp = (msg) => {
    if (ws && ws.readyState === 1) { ws.send(JSON.stringify(msg)); return; }
    if (msg.type === 'key') api('/api/v1/remote/key', { method: 'POST', json: { key: msg.key } }).catch(() => {});
    if (msg.type === 'text') api('/api/v1/remote/text', { method: 'POST', json: { text: msg.text } }).catch(() => {});
  };

  const connectWs = () => {
    if (!token) return;
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    ws = new WebSocket(`${proto}://${location.host}/ws?token=${encodeURIComponent(token)}`);
    ws.onopen = () => { $('#ws-dot').classList.add('ok'); $('#conn-label').textContent = 'Connected (Direct)'; };
    ws.onmessage = (ev) => {
      try {
        const msg = JSON.parse(ev.data);
        if (msg.type === 'vitals') renderVitals(msg.data);
      } catch {}
    };
    ws.onclose = () => {
      $('#ws-dot').classList.remove('ok'); $('#conn-label').textContent = 'Reconnecting…';
      setTimeout(connectWs, 2500);
    };
  };

  const renderVitals = (v) => {
    if (!v) return;
    $('#tv-name').textContent = v.device_name || v.model || 'Smart TV';
    $('#v-cpu').textContent = `${v.cpu_percent || 0}%`;
    $('#v-ram').textContent = `${v.ram_used_pct || 0}%`;
    $('#v-disk').textContent = `${v.storage_free_gb || 0} GB`;
    const np = v.now_playing;
    if (np && np.active && np.title) {
      $('#now-playing').classList.remove('hidden');
      $('#np-state').textContent = (np.state || 'active').toUpperCase();
      $('#np-title').textContent = np.title;
      $('#np-artist').textContent = np.artist || np.package || '';
    } else {
      $('#now-playing').classList.add('hidden');
    }
  };

  const loadVitals = () => api('/api/v1/vitals').then(renderVitals).catch(() => {});
  const loadProcs = () => api('/api/v1/processes').then((d) => {
    $('#proc-list').innerHTML = (d.processes || []).map((p) =>
      `<div class="item"><div class="item-meta"><div class="item-title">${esc(p.label)}</div><div class="item-sub">${esc(p.package)} · ${esc(p.rss_mb)} MB</div></div>` +
      `<button class="chip-btn" data-stop="${esc(p.package)}">Stop</button></div>`).join('') || '<div class="muted">No processes</div>';
    $$('[data-stop]').forEach((b) => b.onclick = async () => { await api('/api/v1/processes/stop', { method: 'POST', json: { package: b.dataset.stop } }); loadProcs(); });
  }).catch(() => {});

  const loadApps = () => api('/api/v1/apps').then((d) => {
    $('#app-list').innerHTML = (d.apps || []).map((a) =>
      `<div class="item"><div class="item-meta"><div class="item-title">${esc(a.label)}</div><div class="item-sub">${esc(a.package)} · ${esc(a.version || '')}</div></div>` +
      `<button class="chip-btn" data-launch="${esc(a.package)}">Open</button></div>`).join('') || '<div class="muted">No apps</div>';
    $$('[data-launch]').forEach((b) => b.onclick = () => api('/api/v1/apps/launch', { method: 'POST', json: { package: b.dataset.launch } }));
  }).catch(() => {});

  const loadFiles = () => api(`/api/v1/files?path=${encodeURIComponent(curDir)}`).then((d) => {
    curDir = d.path || '';
    $('#files-path').textContent = `/sdcard/${curDir}`;
    $('#file-list').innerHTML = (d.files || []).map((f) => {
      const actions = f.dir
        ? `<button class="chip-btn" data-cd="${esc(f.path)}">Open</button>`
        : `${f.is_apk ? `<button class="chip-btn" data-inst="${esc(f.path)}">Install</button>` : ''}` +
          `<a class="chip-btn" href="/api/v1/files/download?path=${encodeURIComponent(f.path)}&token=${encodeURIComponent(token)}">↓</a>`;
      return `<div class="item"><div class="item-meta"><div class="item-title">${f.dir ? '📁 ' : ''}${esc(f.name)}</div><div class="item-sub">${f.dir ? 'Folder' : `${(f.size / 1048576).toFixed(1)} MB`}</div></div><div class="row gap-sm">${actions}</div></div>`;
    }).join('') || '<div class="muted">Empty folder</div>';
    $$('[data-cd]').forEach((b) => b.onclick = () => { curDir = b.dataset.cd; loadFiles(); });
    $$('[data-inst]').forEach((b) => b.onclick = async () => {
      $('#install-status').textContent = 'Installing…';
      const r = await api('/api/v1/install/from_path', { method: 'POST', json: { path: b.dataset.inst } });
      $('#install-status').textContent = r.ok ? `Installed (${r.via})` : (r.error || 'Failed');
    });
  }).catch(() => {});

  const loadDebloat = () => api('/api/v1/debloat').then((d) => {
    $('#debloat-list').innerHTML = (d.items || []).map((i) =>
      `<div class="item"><div class="item-meta"><div class="item-title">${esc(i.label)}</div><div class="item-sub">${esc(i.vendor)} · ${esc(i.reason)}</div></div>` +
      `<button class="chip-btn" data-deb="${esc(i.package)}" data-dis="${esc(i.disabled)}">${i.disabled ? 'Undo' : 'Disable'}</button></div>`).join('') || '<div class="muted">No bloatware detected</div>';
    $$('[data-deb]').forEach((b) => b.onclick = async () => {
      const ep = b.dataset.dis === 'true' ? '/api/v1/debloat/undo' : '/api/v1/debloat/apply';
      await api(ep, { method: 'POST', json: { packages: [b.dataset.deb] } });
      loadDebloat();
    });
  }).catch(() => {});

  const loadTweaks = () => api('/api/v1/tweaks').then((d) => {
    dnsOn = d.private_dns_mode === 'hostname';
    $('#dns-toggle').textContent = dnsOn ? `ON (${d.private_dns_host})` : 'OFF';
  }).catch(() => {});

  const loadTclTv = () => api('/api/v1/tv/tcl/state').then((d) => {
    const card = $('#tcl-tv-card'); if (!card) return;
    if (!d.supported) { card.classList.add('hidden'); return; }
    card.classList.remove('hidden');
    $('#tcl-audio-only-btn').textContent = d.audio_only ? 'ON (Screen Off)' : 'OFF';
    const sel = $('#tcl-audio-output-sel');
    if (sel && Array.isArray(d.audio_output_catalog)) {
      sel.innerHTML = d.audio_output_catalog.map((o) =>
        `<option value="${esc(o.id)}"${o.id === d.audio_output ? ' selected' : ''}>${esc(o.label)}</option>`).join('');
    }
  }).catch(() => {});

  const loadTclAudit = () => api('/api/v1/tv/tcl/audit').then((d) => {
    const list = $('#tcl-audit-list'); if (!list) return;
    list.innerHTML = (d.items || []).map((i) =>
      `<div class="item"><div class="item-meta"><div class="item-title">${esc(i.title)}</div><div class="item-sub">${esc(i.current)} → ${esc(i.recommended)}</div></div>` +
      (i.is_optimal ? '<span>OK</span>' : (i.can_auto_apply ? `<button class="chip-btn" data-tcl-fix="${esc(i.id)}">Fix</button>` : '<span>Manual</span>')) +
      '</div>').join('');
    $$('[data-tcl-fix]').forEach((b) => b.onclick = async () => {
      await api('/api/v1/tv/tcl/optimize', { method: 'POST', json: { id: b.dataset.tclFix } });
      loadTclAudit();
    });
  }).catch(() => {});

  const loadAccess = () => api('/api/v1/access').then((d) => {
    $('#access-list').innerHTML = (d.devices || []).map((dev) =>
      `<div class="item"><div class="item-meta"><div class="item-title">${esc(dev.name)}</div><div class="item-sub">${esc(dev.ip)}</div></div>` +
      `<button class="chip-btn" data-rev="${esc(dev.id)}">Revoke</button></div>`).join('') || '<div class="muted">No paired devices</div>';
    $$('[data-rev]').forEach((b) => b.onclick = async () => { await api('/api/v1/access/revoke', { method: 'POST', json: { id: b.dataset.rev } }); loadAccess(); });
  }).catch(() => {});

  // Wire UI
  $('#pair-btn').onclick = () => pair($('#pin-input').value.trim());
  $('#power-btn').onclick = () => sendWsOrHttp({ type: 'key', key: 'POWER' });
  $$('[data-key]').forEach((b) => b.onclick = () => sendWsOrHttp({ type: 'key', key: b.dataset.key }));
  $('#send-text-btn').onclick = () => { const v = $('#text-input').value; if (v) { sendWsOrHttp({ type: 'text', text: v }); $('#text-input').value = ''; } };
  $('#mode-dpad').onclick = () => { $('#dpad-view').classList.remove('hidden'); $('#touchpad-view').classList.add('hidden'); $('#mode-dpad').classList.add('active'); $('#mode-pad').classList.remove('active'); };
  $('#mode-pad').onclick = () => { $('#dpad-view').classList.add('hidden'); $('#touchpad-view').classList.remove('hidden'); $('#mode-pad').classList.add('active'); $('#mode-dpad').classList.remove('active'); };
  let px = 0, py = 0, moved = false;
  const pad = $('#touchpad-view');
  pad.ontouchstart = (e) => { px = e.touches[0].clientX; py = e.touches[0].clientY; moved = false; };
  pad.ontouchmove = (e) => { moved = true; e.preventDefault(); };
  pad.ontouchend = (e) => {
    const dx = Math.round(e.changedTouches[0].clientX - px);
    const dy = Math.round(e.changedTouches[0].clientY - py);
    if (!moved || (Math.abs(dx) < 12 && Math.abs(dy) < 12)) sendWsOrHttp({ type: 'key', key: 'DPAD_CENTER' });
    else if (Math.abs(dx) > Math.abs(dy)) sendWsOrHttp({ type: 'key', key: dx > 0 ? 'DPAD_RIGHT' : 'DPAD_LEFT' });
    else sendWsOrHttp({ type: 'key', key: dy > 0 ? 'DPAD_DOWN' : 'DPAD_UP' });
  };
  $('#refresh-procs').onclick = loadProcs;
  $('#refresh-apps').onclick = loadApps;
  $('#refresh-debloat').onclick = loadDebloat;
  $('#refresh-access').onclick = loadAccess;
  $('#files-up').onclick = () => { curDir = curDir.includes('/') ? curDir.slice(0, curDir.lastIndexOf('/')) : ''; loadFiles(); };
  $('#apk-file').onchange = async (e) => {
    const f = e.target.files[0]; if (!f) return;
    $('#install-status').textContent = `Uploading ${f.name}…`;
    try {
      const r = await fetch('/api/v1/install', { method: 'POST', headers: { 'Authorization': `Bearer ${token}`, 'X-Filename': encodeURIComponent(f.name) }, body: f });
      const d = await r.json();
      $('#install-status').textContent = d.ok ? `Installed via ${d.via}` : (d.error || 'Failed');
    } catch { $('#install-status').textContent = 'Upload failed'; }
  };
  $('#dns-toggle').onclick = async () => { await api('/api/v1/tweaks', { method: 'POST', json: { key: 'private_dns', value: dnsOn ? 'off' : 'dns.adguard-dns.com' } }); loadTweaks(); };
  const tclAoBtn = $('#tcl-audio-only-btn'); if (tclAoBtn) tclAoBtn.onclick = async () => { await api('/api/v1/tv/tcl/audio_only', { method: 'POST', json: {} }); loadTclTv(); };
  const tclOutSel = $('#tcl-audio-output-sel'); if (tclOutSel) tclOutSel.onchange = async () => { await api('/api/v1/tv/tcl/audio_output', { method: 'POST', json: { output: tclOutSel.value } }); loadTclTv(); };
  const tclSetBtn = $('#tcl-settings-btn'); if (tclSetBtn) tclSetBtn.onclick = () => api('/api/v1/tv/tcl/settings', { method: 'POST', json: { section: 'main' } });
  const tclAuditBtn = $('#tcl-audit-btn'); if (tclAuditBtn) tclAuditBtn.onclick = loadTclAudit;
  const tclOptAllBtn = $('#tcl-optimize-all-btn'); if (tclOptAllBtn) tclOptAllBtn.onclick = async () => { await api('/api/v1/tv/tcl/optimize', { method: 'POST', json: { id: 'all' } }); loadTclAudit(); };
  $$('[data-anim]').forEach((b) => b.onclick = async () => { await api('/api/v1/tweaks', { method: 'POST', json: { key: 'animation_scale', value: b.dataset.anim } }); loadTweaks(); });
  $('#clear-cache-btn').onclick = () => api('/api/v1/tweaks', { method: 'POST', json: { key: 'clear_caches', value: '' } });
  $('#shell-run').onclick = async () => {
    const cmd = $('#shell-input').value.trim(); if (!cmd) return;
    $('#shell-out').textContent = 'Running…';
    const r = await api('/api/v1/shell', { method: 'POST', json: { command: cmd } });
    $('#shell-out').textContent = r.ok ? (r.output || '(no output)') : (r.error || 'Error');
  };
  $$('.nav').forEach((n) => n.onclick = () => {
    $$('.nav').forEach((x) => x.classList.remove('active')); n.classList.add('active');
    $$('.tab').forEach((t) => t.classList.remove('active')); $(`#tab-${n.dataset.tab}`).classList.add('active');
    if (n.dataset.tab === 'apps') { loadProcs(); loadApps(); }
    if (n.dataset.tab === 'files') loadFiles();
    if (n.dataset.tab === 'tweaks') { loadTweaks(); loadTclTv(); loadDebloat(); }
    if (n.dataset.tab === 'monitor') { loadVitals(); loadAccess(); }
  });

  // Auto-pair from QR URL hash (#pair=secret)
  const hashMatch = location.hash.match(/pair=([a-f0-9]+)/i);
  if (hashMatch) { history.replaceState(null, '', '/'); pair(hashMatch[1]); }
  else if (token) { connectWs(); loadVitals(); }
  else showPair();
})();
