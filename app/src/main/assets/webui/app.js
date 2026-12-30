(function () {
  'use strict';

  var TOKEN_KEY = 'ex2_token';
  var THEME_KEY = 'ex2_scheme';
  var POLL_MS = 2000;

  var token = '';
  var state = null;
  var activeTab = 'overview';
  var offline = false;
  var authFailed = false;
  var started = false;
  var interactingUntil = 0;
  var openWidgets = new Set();
  var openGroups = new Set();
  var bindings = [];
  var actions = [];
  var confirmArmed = null;
  var toastTimer = null;
  var pollTimer = null;
  var refreshing = false;
  var renderPending = false;

  var appEl = document.getElementById('app');
  var contentEl = document.getElementById('content');
  var lockEl = document.getElementById('lockScreen');
  var navEl = document.getElementById('bottomNav');
  var toastEl = document.getElementById('toast');

  // ------------------------------------------------------------ utilities

  function $(sel, root) { return (root || document).querySelector(sel); }
  function $$(sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); }

  function esc(v) {
    return String(v == null ? '' : v).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }

  // Собственный набор SVG-иконок (единый стиль: 24×24, stroke 1.8, round).
  var ICONS = {
    power: '<path d="M12 3.5v8"/><path d="M6.6 6.9a8 8 0 1 0 10.8 0"/>',
    minus: '<path d="M5 12h14"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    clean: '<path d="M11 3l1.7 4.3L17 9l-4.3 1.7L11 15l-1.7-4.3L5 9l4.3-1.7z"/><path d="M18.5 14l.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9z"/>',
    split: '<rect x="3" y="4.5" width="18" height="15" rx="3.2"/><path d="M12 4.5v15"/>',
    lock: '<rect x="5" y="10.5" width="14" height="10" rx="3"/><path d="M8 10.5V7.5a4 4 0 0 1 8 0v3"/><path d="M12 14.5v2.5"/>',
    camera: '<path d="M4 8h3l1.5-2h7L17 8h3a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1z"/><circle cx="12" cy="13.5" r="3.2"/>',
    volume: '<path d="M4 9.5v5h3.5l4.5 3.8V5.7L7.5 9.5z"/><path d="M15.5 9.2a4 4 0 0 1 0 5.6"/><path d="M18 6.7a7.5 7.5 0 0 1 0 10.6"/>',
    mute: '<path d="M4 9.5v5h3.5l4.5 3.8V5.7L7.5 9.5z"/><path d="M16 9.5l5 5M21 9.5l-5 5"/>',
    reset: '<path d="M4 4.5v5.5h5.5"/><path d="M4.6 10A8 8 0 1 1 5.8 16.4"/>',
    snow: '<path d="M12 2.5v19M4 6.5l16 11M20 6.5l-16 11"/><path d="M12 5.5L9.8 3.3M12 5.5l2.2-2.2M12 18.5l-2.2 2.2M12 18.5l2.2 2.2"/>',
    recirc: '<path d="M4 11a8 8 0 0 1 13.6-5.7L19 6.7"/><path d="M19 3v3.8h-3.8"/><path d="M20 13a8 8 0 0 1-13.6 5.7L5 17.3"/><path d="M5 21v-3.8h3.8"/>',
    defrost: '<rect x="4" y="12" width="16" height="8.5" rx="2.6"/><path d="M8 9c0-1.4.9-1.5.9-2.8M12 9c0-1.4.9-1.5.9-2.8M16 9c0-1.4.9-1.5.9-2.8"/>',
    windshield: '<path d="M4.5 6.2C8 5.2 16 5.2 19.5 6.2l1 6.6c-4 1.5-13 1.5-17 0z"/><path d="M8.5 9.6c1.1-.9 2.2-.9 3.5 0s2.4.9 3.5 0"/>',
    glassHeat: '<path d="M4.5 5.8C8 4.8 16 4.8 19.5 5.8l1 6.2c-4 1.4-13 1.4-17 0z"/><path d="M8 15.2c0 1.4.9 1.5.9 2.8M12 15.2c0 1.4.9 1.5.9 2.8M16 15.2c0 1.4.9 1.5.9 2.8"/>',
    steering: '<circle cx="12" cy="12" r="8.8"/><circle cx="12" cy="12" r="3"/><path d="M12 15v5.8M9.4 13.3L4 11.2M14.6 13.3L20 11.2"/>',
    timer: '<circle cx="12" cy="13.2" r="7.8"/><path d="M12 9.2v4l2.6 2.4M9.2 2.8h5.6"/>',
    sliders: '<path d="M4 7h8.5M17 7h3M4 17h3M11.5 17H20"/><circle cx="15" cy="7" r="2.1"/><circle cx="9" cy="17" r="2.1"/>',
    chevron: '<path d="M9 6l6 6-6 6"/>'
  };

  function ic(name, cls) {
    return '<svg class="ic' + (cls ? ' ' + cls : '') + '" viewBox="0 0 24 24" aria-hidden="true">' +
      (ICONS[name] || '') + '</svg>';
  }

  // Своя векторная иллюстрация для hero-карточки (без сторонних изображений).
  function heroCarArt() {
    return '<svg class="hero-car-svg" viewBox="0 0 320 180" aria-hidden="true">' +
      '<ellipse class="art-ground" cx="160" cy="153" rx="128" ry="12"/>' +
      '<path class="art-line" d="M38 126c1-17 15-27 36-30l30-5c14-19 34-29 62-30 27-1 48 8 64 26l25 7c15 4 23 12 26 27l1 5h-30c-1-17-13-29-30-29s-29 12-30 29H99c-1-17-13-29-30-29s-29 12-30 29H28c-1-8 2-13 10-14z"/>' +
      '<circle class="art-wheel" cx="69" cy="126" r="20"/><circle class="art-wheel" cx="234" cy="126" r="20"/>' +
      '<circle class="art-wheel" cx="69" cy="126" r="9"/><circle class="art-wheel" cx="234" cy="126" r="9"/>' +
      '<path class="art-line" d="M112 90c12-13 27-20 47-21 21-1 37 6 51 21"/>' +
      '<path class="art-line" d="M161 69v21M112 90h98"/>' +
      '<path class="art-accent" d="M268 80l-14 19h10l-4 16 16-21h-10z"/>' +
      '<path class="art-line" d="M244 94h16"/>' +
      '</svg>';
  }

  function rangeStyle(value, min, max) {
    var v = Number(value); if (!isFinite(v)) v = min;
    var pct = max > min ? ((v - min) / (max - min)) * 100 : 0;
    pct = Math.max(0, Math.min(100, pct));
    return '--pct:' + Math.round(pct) + '%';
  }

  function num(v) {
    if (v == null || v === '' || typeof v === 'boolean') return null;
    var n = Number(v);
    return isFinite(n) ? n : null;
  }

  function fmt(v, d, suffix) {
    var n = num(v);
    return n == null ? '—' : n.toFixed(d == null ? 1 : d) + (suffix || '');
  }

  function fmt0(v, suffix) { return fmt(v, 0, suffix); }

  function fmtDate(ms) {
    var d = new Date(Number(ms) || 0);
    if (!isFinite(d.getTime()) || d.getTime() <= 0) return '—';
    var dd = ('0' + d.getDate()).slice(-2) + '.' + ('0' + (d.getMonth() + 1)).slice(-2);
    var tt = ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2);
    return dd + ' ' + tt;
  }

  function fmtDur(ms) {
    if (!(ms > 0)) return '—';
    var m = Math.round(ms / 60000);
    if (m < 60) return m + ' мин';
    return Math.floor(m / 60) + ' ч ' + (m % 60) + ' мин';
  }

  function toast(text, tone) {
    if (!toastEl) return;
    toastEl.textContent = text;
    toastEl.dataset.tone = tone || 'ok';
    toastEl.classList.add('show');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.classList.remove('show'); }, 2600);
  }

  function C() { return (state && state.car) || {}; }
  function CL() { return (state && state.climate) || {}; }
  function W() { return (state && state.widgets) || {}; }
  function WG() { return W().global || {}; }
  function CS() { return (state && state.carSettings) || {}; }
  function SY() { return (state && state.system) || {}; }
  function J() { return (state && state.journey) || {}; }

  // ------------------------------------------------------------ binding helpers

  function bind(payload) {
    bindings.push(payload);
    return bindings.length - 1;
  }

  function act(payload) {
    actions.push(payload);
    return actions.length - 1;
  }

  function sw(label, hint, checked, payload, disabled) {
    var html = '<label class="switch-row' + (disabled ? ' disabled' : '') + '"><span class="sw-text"><b>' +
      esc(label) + '</b>' + (hint ? '<small>' + esc(hint) + '</small>' : '') + '</span>' +
      '<input type="checkbox" class="switch" data-bind="' + bind(payload) + '"' +
      (checked ? ' checked' : '') + (disabled ? ' disabled' : '') + '></label>';
    return html;
  }

  function seg(label, options, value, payload, opts) {
    opts = opts || {};
    var cls = 'segmented' + (opts.wrap ? ' wrap-btns' : '') + (opts.tight ? ' tight' : '');
    var dis = opts.disabled ? ' disabled' : '';
    var buttons = options.map(function (o) {
      var pressed = String(o.v) === String(value);
      var p = Object.assign({}, payload, { value: o.v });
      return '<button type="button" data-act="' + act(p) + '" aria-pressed="' + pressed + '"' + dis + '>' +
        esc(o.l) + '</button>';
    }).join('');
    return '<div class="field">' +
      (label ? '<div class="field-label"><span>' + esc(label) + '</span></div>' : '') +
      '<div class="' + cls + '">' + buttons + '</div>' +
      (opts.hint ? '<small class="field-hint">' + esc(opts.hint) + '</small>' : '') + '</div>';
  }

  function selectField(label, options, value, payload, hint) {
    var opts = options.map(function (o) {
      return '<option value="' + esc(o.v) + '"' + (String(o.v) === String(value) ? ' selected' : '') + '>' +
        esc(o.l) + '</option>';
    }).join('');
    return '<div class="field"><label class="field-label"><span>' + esc(label) + '</span></label>' +
      '<select class="select" data-bind="' + bind(payload) + '">' + opts + '</select>' +
      (hint ? '<small class="field-hint">' + esc(hint) + '</small>' : '') + '</div>';
  }

  function rangeField(label, min, max, step, value, payload, unit) {
    var v = Number(value);
    if (!isFinite(v)) v = min;
    v = Math.max(min, Math.min(max, v));
    var idx = bind(payload);
    return '<div class="field"><div class="field-label"><span>' + esc(label) + '</span>' +
      '<output>' + esc(v) + esc(unit || '') + '</output></div>' +
      '<input type="range" min="' + min + '" max="' + max + '" step="' + step + '" value="' + v +
      '" style="' + rangeStyle(v, min, max) + '" data-bind="' + idx + '" data-unit="' + esc(unit || '') + '"></div>';
  }

  function actionBtn(label, payload, opts) {
    opts = opts || {};
    var cls = opts.cls || 'secondary-btn';
    return '<button type="button" class="' + cls + '" data-act="' + act(payload) + '"' +
      (opts.confirmKey ? ' data-confirm="' + esc(opts.confirmKey) + '"' : '') +
      (opts.disabled ? ' disabled' : '') + '>' + esc(label) + '</button>';
  }

  function tile(title, sub, payload, opts) {
    opts = opts || {};
    return '<button type="button" class="tile-btn" data-act="' + act(payload) + '"' +
      (opts.pressed != null ? ' aria-pressed="' + (opts.pressed ? 'true' : 'false') + '"' : '') +
      (opts.tone ? ' data-tone="' + opts.tone + '"' : '') +
      (opts.disabled ? ' disabled' : '') + '>' +
      (opts.ico ? '<span class="tile-ico">' + ic(opts.ico) + '</span>' : '') +
      '<span class="tile-title">' + esc(title) + '</span>' +
      (sub ? '<span class="tile-sub">' + esc(sub) + '</span>' : '') + '</button>';
  }

  function group(id, title, body) {
    return '<details class="group" data-group="' + esc(id) + '"' + (openGroups.has(id) ? ' open' : '') + '>' +
      '<summary>' + esc(title) + '</summary><div class="group-body">' + body + '</div></details>';
  }

  function kv(label, value) {
    return '<div class="kv-row"><dt>' + esc(label) + '</dt><dd>' + esc(value) + '</dd></div>';
  }

  // ------------------------------------------------------------ api

  function readPairToken() {
    try {
      var m = /[#&]pair=([A-Za-z0-9_-]+)/.exec(location.hash || '');
      if (m) {
        token = m[1];
        localStorage.setItem(TOKEN_KEY, token);
        history.replaceState(null, '', location.pathname + location.search);
        return;
      }
    } catch (e) { /* ignore */ }
    try { token = localStorage.getItem(TOKEN_KEY) || ''; } catch (e) { token = ''; }
  }

  function api(path, opts) {
    opts = opts || {};
    var headers = Object.assign({ 'X-Ex2-Token': token }, opts.headers || {});
    opts.headers = headers;
    return fetch(path, opts).then(function (r) {
      if (r.status === 401) {
        authFailed = true;
        showLock('Токен недействителен. Отсканируйте QR-код заново.');
        throw new Error('unauthorized');
      }
      return r.json().catch(function () { return { ok: false, error: 'Некорректный ответ ГУ' }; });
    });
  }

  function post(payload) {
    if (!token) return;
    api('/api/action', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function (r) {
      if (!r.ok) {
        toast(r.error || 'Ошибка', 'warn');
      } else if (r.pending) {
        toast('Выполняется…', 'info');
      }
      setTimeout(function () { refresh(); }, 250);
      setTimeout(function () { refresh(); }, 1400);
    }).catch(function () {
      if (!authFailed) toast('Нет связи с ГУ', 'warn');
    });
  }

  function refresh() {
    if (!token || refreshing) return Promise.resolve();
    refreshing = true;
    return api('/api/state').then(function (s) {
      refreshing = false;
      if (s && s.ok) {
        state = s;
        offline = false;
        authFailed = false;
        render();
      } else if (!state) {
        offline = true;
        renderConnection();
      }
    }).catch(function () {
      refreshing = false;
      offline = true;
      renderConnection();
    });
  }

  function schedulePoll(ms) {
    if (pollTimer) clearTimeout(pollTimer);
    pollTimer = setTimeout(function () {
      if (!authFailed && token) refresh();
      schedulePoll(document.hidden ? 8000 : POLL_MS);
    }, ms);
  }

  // ------------------------------------------------------------ auth/lock ui

  function showLock(message) {
    if (lockEl) lockEl.classList.add('show');
    if (appEl) appEl.hidden = true;
    if (navEl) navEl.hidden = true;
    var err = document.getElementById('pairError');
    if (err) err.textContent = message || '';
    if (started) {
      started = false;
      if (pollTimer) clearTimeout(pollTimer);
    }
  }

  function startApp() {
    started = true;
    authFailed = false;
    if (lockEl) lockEl.classList.remove('show');
    if (appEl) appEl.hidden = false;
    if (navEl) navEl.hidden = false;
    setTab(activeTab, true);
    refresh().then(function () { schedulePoll(POLL_MS); });
  }

  function connectFromInput() {
    var input = document.getElementById('pairInput');
    var err = document.getElementById('pairError');
    var raw = (input && input.value || '').trim();
    if (!raw) { if (err) err.textContent = 'Введите ссылку или токен'; return; }
    var m = /[#&]pair=([A-Za-z0-9_-]+)/.exec(raw);
    if (m) token = m[1];
    else if (/^[A-Za-z0-9_-]{16,}$/.test(raw)) token = raw;
    else {
      // возможно, вставили только хвост URL
      var m2 = /pair=([A-Za-z0-9_-]+)/.exec(raw);
      if (m2) token = m2[1];
      else { if (err) err.textContent = 'Не удалось распознать токен'; return; }
    }
    try { localStorage.setItem(TOKEN_KEY, token); } catch (e) { /* ignore */ }
    if (input) input.value = '';
    if (err) err.textContent = '';
    startApp();
  }

  // ------------------------------------------------------------ nav / theme

  function setTab(name, silent) {
    if (!name) return;
    activeTab = name;
    var navName = name === 'more' ? 'car' : name;
    $$('.tab-pane').forEach(function (p) {
      p.classList.toggle('active', p.dataset.pane === name);
    });
    $$('.nav-btn').forEach(function (b) {
      b.setAttribute('aria-selected', b.dataset.tab === navName ? 'true' : 'false');
    });
    if (!silent) {
      render();
      window.scrollTo({ top: 0, behavior: 'instant' in window ? 'instant' : 'auto' });
    }
  }

  function applyScheme() {
    var scheme = 'auto';
    try { scheme = localStorage.getItem(THEME_KEY) || 'auto'; } catch (e) { /* ignore */ }
    if (scheme === 'light' || scheme === 'dark') {
      document.documentElement.setAttribute('data-scheme', scheme);
    } else {
      document.documentElement.removeAttribute('data-scheme');
    }
    var btn = document.getElementById('themeBtn');
    if (btn) btn.title = 'Тема: ' + (scheme === 'auto' ? 'как в системе' : scheme === 'light' ? 'светлая' : 'тёмная');
  }

  function cycleTheme() {
    var cur = 'auto';
    try { cur = localStorage.getItem(THEME_KEY) || 'auto'; } catch (e) { /* ignore */ }
    var next = cur === 'auto' ? 'light' : cur === 'light' ? 'dark' : 'auto';
    try { localStorage.setItem(THEME_KEY, next); } catch (e) { /* ignore */ }
    applyScheme();
    toast('Тема: ' + (next === 'auto' ? 'как в системе' : next === 'light' ? 'светлая' : 'тёмная'), 'info');
  }

  // ------------------------------------------------------------ render loop

  function canRender() {
    if (Date.now() < interactingUntil) return false;
    var ae = document.activeElement;
    if (ae && appEl && appEl.contains(ae)) {
      if (ae.tagName === 'SELECT' || ae.tagName === 'TEXTAREA') return false;
      if (ae.tagName === 'INPUT' && ae.type !== 'checkbox' && ae.type !== 'range') return false;
    }
    return true;
  }

  function render(force) {
    if (!state || !state.ok || !started) return;
    renderConnection();
    if (!force && !canRender()) return;
    bindings = [];
    actions = [];
    var panes = {
      overview: document.getElementById('tab-overview'),
      climate: document.getElementById('tab-climate'),
      widgets: document.getElementById('tab-widgets'),
      trips: document.getElementById('tab-trips'),
      car: document.getElementById('tab-car'),
      more: document.getElementById('tab-more')
    };
    if (panes.overview) panes.overview.innerHTML = renderOverview();
    if (panes.climate) panes.climate.innerHTML = renderClimate();
    if (panes.widgets) panes.widgets.innerHTML = renderWidgets();
    if (panes.trips) panes.trips.innerHTML = renderTrips();
    if (panes.car) panes.car.innerHTML = renderCar();
    if (panes.more) panes.more.innerHTML = renderMore();
    renderPending = false;
  }

  function renderConnection() {
    var dot = document.getElementById('connDot');
    var text = document.getElementById('connText');
    if (!dot || !text) return;
    if (offline) {
      dot.dataset.state = 'offline';
      text.textContent = 'Нет связи с ГУ';
      if (contentEl) contentEl.classList.add('stale');
      return;
    }
    if (contentEl) contentEl.classList.remove('stale');
    var c = C();
    var host = '';
    try {
      if (state.server && state.server.url) host = state.server.url.replace(/^https?:\/\//, '').replace(/\/$/, '');
    } catch (e) { /* ignore */ }
    if (c.charging) {
      dot.dataset.state = 'charging';
      text.textContent = (host ? host + ' · ' : '') + 'зарядка';
    } else {
      dot.dataset.state = 'ok';
      text.textContent = (host ? host + ' · ' : '') + 'на связи';
    }
  }

  // ------------------------------------------------------------ overview

  function renderOverview() {
    var c = C(), cl = CL(), sy = SY(), j = J();
    var soc = num(c.soc);
    var socPct = soc == null ? 0 : Math.max(0, Math.min(100, soc));
    var charging = !!c.charging;
    var bits = [];
    if (charging) bits.push('Зарядка' + (num(c.chargePowerKw) != null ? ' · ' + fmt(c.chargePowerKw, 1, ' кВт') : ''));
    if (j.liveTrip) bits.push('Идёт поездка · ' + fmt(j.liveTrip.km, 1, ' км'));
    if (j.liveCharge) bits.push('Идёт зарядка · ' + fmt(j.liveCharge.powerKw, 1, ' кВт'));
    if (c.ignition === true) bits.push('Зажигание включено');
    else if (!charging && !j.liveTrip && !j.liveCharge) bits.push('Автомобиль в покое');
    var gear = c.gearLabel || '—';
    var html = '';

    html += '<div class="hero-card" data-charging="' + (charging ? 1 : 0) + '">' +
      '<div class="hero-art">' + heroCarArt() + '</div>' +
      '<div class="hero-body">' +
        '<p class="hero-status">' + esc(bits.join(' · ')) +
          ' <span class="badge ' + (gear === 'P' ? 'ok' : 'info') + '">' + esc(gear) + '</span>' +
          (c.wifi ? ' <span class="badge">Wi‑Fi ' + esc(c.wifiLevel != null ? c.wifiLevel : 0) + '/4</span>' : '') +
        '</p>' +
        '<div class="hero-soc">' + (soc == null ? '—' : Math.round(soc)) + '<small>%</small></div>' +
        '<div class="hero-sub">' + fmt(c.range, 0, ' км') + ' запаса хода</div>' +
      '</div>' +
      '<div class="soc-bar"><div class="soc-bar-fill" style="width:' + socPct + '%"></div></div>' +
      '<div class="hero-stats">' +
        '<div><strong>' + fmt0(c.soc, '%') + '</strong><span>Заряд</span></div>' +
        '<div><strong>' + fmt(c.range, 0, ' км') + '</strong><span>Запас хода</span></div>' +
        '<div><strong>' + fmt(c.batteryKwh, 1, ' кВт·ч') + '</strong><span>Батарея</span></div>' +
        '<div><strong>' + fmt(c.aux12v, 1, ' В') + '</strong><span>12 В</span></div>' +
      '</div>' +
    '</div>';

    // Климат — мини-управление
    var target = num(cl.target);
    html += '<div class="card">' +
      '<div class="card-head"><h2>Климат</h2><span class="meta">' +
        (cl.enabled ? (cl.mode === 1 ? 'Гибкий режим' : 'Авторежим') : 'Автоклимат выкл') + '</span></div>' +
      '<div class="stepper-row">' +
        '<button type="button" class="power-btn" aria-pressed="' + (cl.enabled ? 'true' : 'false') +
          '" data-act="' + act({ action: 'climate.enabled', value: !cl.enabled }) + '" title="Автоклимат">' + ic('power') + '</button>' +
        '<div class="stepper">' +
          '<button type="button" data-act="' + act({ action: 'climate.targetStep', delta: -1 }) + '" aria-label="Холоднее">' + ic('minus') + '</button>' +
          '<strong>' + (target == null ? '—' : Math.round(target) + '°') + '</strong>' +
          '<button type="button" data-act="' + act({ action: 'climate.targetStep', delta: 1 }) + '" aria-label="Теплее">' + ic('plus') + '</button>' +
        '</div>' +
      '</div>' +
      '<div class="card-foot">' + esc(cl.status || '—') + '</div>' +
      '<div class="kv-list" style="margin-top:8px">' +
        kv('Вентилятор', liveFanText(cl.live)) +
        kv('Обдув', ventText(cl.live && cl.live.vent)) +
        kv('AC / рециркуляция', boolText(cl.live && cl.live.ac) + ' / ' + boolText(cl.live && cl.live.recirc)) +
      '</div>' +
      '<div class="btn-row"><button type="button" class="secondary-btn" data-tab-link="climate">Открыть климат</button></div>' +
    '</div>';

    // Автомобиль
    var carRows = '';
    carRows += kv('Снаружи', fmt(c.outside, 1, '°C'));
    carRows += kv('В салоне', num(c.cabin) != null ? fmt(c.cabin, 1, '°C') : fmt(c.inside, 1, '°C'));
    carRows += kv('Цель климата', fmt(cl.target, 0, '°C'));
    carRows += kv('Режим движения', c.driveLabel || '—');
    carRows += kv('Рекуперация', c.regenLabel || '—');
    carRows += kv('Пробег', fmt(c.odometer, 0, ' км'));
    carRows += kv('Поездка', fmt(c.tripKm, 1, ' км'));
    carRows += kv('Расход', fmt(c.avg, 1, ' кВт·ч/100 км'));
    if (num(c.speed) != null && c.speed > 0.5) carRows += kv('Скорость', fmt(c.speed, 0, ' км/ч'));
    html += '<div class="card"><div class="card-head"><h2>Автомобиль</h2>' +
      (c.ready === false ? '<span class="badge warn">нет связи с CAN</span>' : '') +
      '</div><dl class="kv-list">' + carRows + '</dl>' +
      (c.error ? '<div class="card-foot">' + esc(c.error) + '</div>' : '') + '</div>';

    // Медиа
    if (c.media && c.media.has) {
      html += '<div class="card tight"><div class="card-head"><h2>Сейчас играет</h2>' +
        '<span class="badge ' + (c.media.playing ? 'ok' : '') + '">' + (c.media.playing ? 'играет' : 'пауза') + '</span></div>' +
        '<div class="wrap"><b>' + esc(c.media.title || '—') + '</b></div>' +
        (c.media.artist ? '<div class="meta">' + esc(c.media.artist) + '</div>' : '') +
        '</div>';
    }

    // Последняя поездка / зарядка
    var trips = j.trips || [];
    var charges = j.charges || [];
    if (trips.length) {
      html += '<div class="card tight"><div class="card-head"><h2>Последняя поездка</h2>' +
        '<span class="meta">' + esc(fmtDate(trips[trips.length - 1].startMs)) + '</span></div>' +
        tripRow(trips[trips.length - 1]) +
        '<div class="btn-row"><button type="button" class="secondary-btn" data-tab-link="trips">Все поездки и зарядки</button></div>' +
        '</div>';
    }
    if (charges.length) {
      html += '<div class="card tight"><div class="card-head"><h2>Последняя зарядка</h2>' +
        '<span class="meta">' + esc(fmtDate(charges[charges.length - 1].startMs)) + '</span></div>' +
        chargeRow(charges[charges.length - 1]) + '</div>';
    }

    // Быстрые действия
    var vol = num(sy.volume);
    var quick = '';
    quick += tile('Очистка экрана', 'Протереть дисплей', { action: 'system.action', name: 'screenClean' }, { ico: 'clean' });
    quick += tile(sy.splitActive ? 'Свернуть 2 экрана' : '2 экрана', 'Разделение экрана',
      { action: 'system.action', name: 'splitPanel' }, { ico: 'split', pressed: !!sy.splitActive });
    quick += tile('Блокировка', 'Экран блокировки', { action: 'system.action', name: 'lock' }, { ico: 'lock' });
    quick += tile('Скриншот', 'Снимок экрана ГУ', { action: 'system.action', name: 'screenshot' }, { ico: 'camera' });
    quick += tile(sy.muted ? 'Включить звук' : 'Выключить звук', 'Медиа', { action: 'system.set', key: 'mute', value: !sy.muted },
      { ico: sy.muted ? 'volume' : 'mute', pressed: !!sy.muted, tone: 'warm' });
    quick += tile('Сброс поездки', 'Пробег поездки → 0', { action: 'car.action', name: 'resetTrip' }, { ico: 'reset' });
    quick += tile('Громкость −', vol == null ? '' : vol + '%', { action: 'system.set', key: 'volumeStep', value: -5 }, { ico: 'minus' });
    quick += tile('Громкость +', vol == null ? '' : vol + '%', { action: 'system.set', key: 'volumeStep', value: 5 }, { ico: 'plus' });
    html += '<div class="card"><div class="card-head"><h2>Быстрые действия</h2></div><div class="tile-grid">' + quick + '</div></div>';

    return html;
  }

  function liveFanText(live) {
    if (!live) return '—';
    var f = num(live.fan);
    return f == null ? '—' : (f === 0 ? 'Выкл' : String(f));
  }

  function boolText(v) {
    if (v === true) return 'Вкл';
    if (v === false) return 'Выкл';
    return '—';
  }

  var VENT_LABELS = { 1: 'Лицо', 2: 'Ноги', 3: 'Лицо + ноги', 4: 'Стекло', 6: 'Стекло + ноги' };

  function ventText(v) {
    if (v == null) return '—';
    return VENT_LABELS[v] || ('Режим ' + v);
  }

  function tripRow(t) {
    return '<div class="list-row"><div><b>' + fmt(t.km, 1, ' км') + '</b>' +
      '<span class="meta">' + fmtDur((t.endMs || 0) - (t.startMs || 0)) + ' · ср. ' + fmt0(t.avgKmh, ' км/ч') +
      ' · макс ' + fmt0(t.maxKmh, ' км/ч') + '</span></div>' +
      '<div class="right"><b>' + fmt(t.kwh, 1, ' кВт·ч') + '</b>' +
      '<span class="meta">' + (t.socStart != null && t.socEnd != null ? t.socStart + '→' + t.socEnd + '%' : '') + '</span></div></div>';
  }

  function chargeRow(ch) {
    return '<div class="list-row"><div><b>+' + fmt(ch.addedKwh, 2, ' кВт·ч') + '</b>' +
      '<span class="meta">' + fmtDur((ch.endMs || 0) - (ch.startMs || 0)) +
      ' · ср. ' + fmt(ch.powerKw, 1, ' кВт') + ' · пик ' + fmt(ch.peakKw, 1, ' кВт') + '</span></div>' +
      '<div class="right"><b>' + (ch.socStart != null ? ch.socStart + '→' + (ch.socNow != null ? ch.socNow : '?') + '%' : '—') + '</b>' +
      '<span class="meta">' + (ch.estimated ? 'оценка' : '') + '</span></div></div>';
  }

  // ------------------------------------------------------------ climate

  function renderClimate() {
    var cl = CL(), live = cl.live || {};
    var target = num(cl.target);
    var html = '';
    var sensor = cl.sensor || {};
    var sensorLine = '';
    if (!sensor.mac) {
      sensorLine = 'Датчик салона не выбран — выберите его в приложении на ГУ (Климат → Найти датчик).';
    } else if (num(sensor.temp) != null && sensor.ageSec >= 0) {
      sensorLine = 'Салон ' + fmt(sensor.temp, 1, '°C') + ' · влажность ' + (sensor.hum >= 0 ? sensor.hum + '%' : '—') +
        ' · батарея ' + (sensor.batt >= 0 ? sensor.batt + '%' : '—') + ' · ' + (sensor.ageSec < 120 ? sensor.ageSec + ' с назад' : Math.round(sensor.ageSec / 60) + ' мин назад');
    } else {
      sensorLine = 'Ожидание данных датчика салона';
    }

    html += '<div class="hero-card hero-climate">' +
      '<div class="hero-body">' +
        '<p class="hero-status">' + esc(cl.enabled ? (cl.mode === 1 ? 'Автоклимат · Гибкий' : 'Автоклимат · Авто') : 'Ручное управление') +
          ' <span class="badge ' + (cl.enabled ? 'ok' : '') + '">' + (cl.enabled ? 'включён' : 'выключен') + '</span></p>' +
        '<div class="stepper-row" style="margin-top:6px">' +
          '<button type="button" class="power-btn" aria-pressed="' + (cl.enabled ? 'true' : 'false') +
            '" data-act="' + act({ action: 'climate.enabled', value: !cl.enabled }) + '" title="Автоклимат">' + ic('power') + '</button>' +
          '<div class="stepper">' +
            '<button type="button" data-act="' + act({ action: 'climate.targetStep', delta: -1 }) + '" aria-label="Холоднее">' + ic('minus') + '</button>' +
            '<strong>' + (target == null ? '—' : Math.round(target) + '°') + '</strong>' +
            '<button type="button" data-act="' + act({ action: 'climate.targetStep', delta: 1 }) + '" aria-label="Теплее">' + ic('plus') + '</button>' +
          '</div>' +
        '</div>' +
      '</div>' +
      '<div class="hero-stats" style="grid-template-columns:1fr">' +
        '<div><strong style="font-size:0.86rem;white-space:normal">' + esc(cl.status || '—') + '</strong>' +
        '<span>' + esc(sensorLine) + '</span></div>' +
      '</div>' +
    '</div>';

    // Ручное управление
    var manual = '';
    var fan = num(live.fan);
    var fanBars = '<div class="fan-row"><span class="fan-label">' + (fan == null ? 'Вент. —' : (fan === 0 ? 'Выкл' : 'Вент. ' + fan)) + '</span><div class="fan-bars">';
    for (var i = 1; i <= 8; i++) {
      var lvl = i - 1;
      fanBars += '<button type="button" data-act="' + act({ action: 'climate.manual', channel: 'fan', value: lvl }) +
        '" aria-pressed="' + (fan === lvl ? 'true' : 'false') + '" title="Вентилятор ' + lvl + '"><i></i></button>';
    }
    fanBars += '</div></div>';
    manual += '<div class="field">' + fanBars + '</div>';
    manual += seg('Направление обдува', [
      { v: 1, l: 'Лицо' }, { v: 2, l: 'Ноги' }, { v: 3, l: 'Лицо + ноги' },
      { v: 4, l: 'Стекло' }, { v: 6, l: 'Стекло + ноги' }
    ], live.vent, { action: 'climate.manual', channel: 'vent' }, { wrap: true, tight: true });

    var tiles = '';
    tiles += tile('AC', boolText(live.ac), { action: 'climate.manual', channel: 'ac', value: !live.ac }, { pressed: live.ac === true, tone: 'teal', ico: 'snow' });
    tiles += tile('Рециркуляция', boolText(live.recirc), { action: 'climate.manual', channel: 'recirc', value: !live.recirc }, { pressed: live.recirc === true, tone: 'teal', ico: 'recirc' });
    tiles += tile('Обогрев стекла', boolText(live.rearDefrost), { action: 'climate.manual', channel: 'rearDefrost', value: !live.rearDefrost }, { pressed: live.rearDefrost === true, tone: 'warm', ico: 'defrost' });
    tiles += tile('Макс. обдув стекла', boolText(live.frontMaxDefrost), { action: 'climate.manual', channel: 'frontMaxDefrost', value: !live.frontMaxDefrost }, { pressed: live.frontMaxDefrost === true, tone: 'warm', ico: 'windshield' });
    tiles += tile('Обогрев лобового', boolText(live.windshieldHeat), { action: 'climate.manual', channel: 'windshieldHeat', value: !live.windshieldHeat }, { pressed: live.windshieldHeat === true, tone: 'warm', ico: 'glassHeat' });
    tiles += tile('Обогрев руля', boolText(live.wheelHeat), { action: 'climate.manual', channel: 'wheelHeat', value: !live.wheelHeat }, { pressed: live.wheelHeat === true, tone: 'warm', ico: 'steering' });
    tiles += tile('Комфорт на стоянке', boolText(live.parkingComfort), { action: 'climate.manual', channel: 'parkingComfort', value: !live.parkingComfort }, { pressed: live.parkingComfort === true, tone: 'teal', ico: 'timer' });
    manual += '<div class="tile-grid" style="margin-top:12px">' + tiles + '</div>';
    manual += '<div class="field" style="margin-top:14px">' +
      seg('Обогрев сиденья водителя', [{ v: 0, l: 'Выкл' }, { v: 1, l: '1' }, { v: 2, l: '2' }, { v: 3, l: '3' }],
        live.seatDriver == null ? 0 : live.seatDriver, { action: 'climate.manual', channel: 'seatDriver' }) +
      seg('Обогрев сиденья пассажира', [{ v: 0, l: 'Выкл' }, { v: 1, l: '1' }, { v: 2, l: '2' }, { v: 3, l: '3' }],
        live.seatPassenger == null ? 0 : live.seatPassenger, { action: 'climate.manual', channel: 'seatPassenger' }) +
    '</div>';
    html += '<div class="card"><div class="card-head"><h2>Ручное управление</h2><span class="meta">сразу на автомобиле</span></div>' + manual + '</div>';

    // Режим термостата
    var modeHtml = seg('Режим термостата', [{ v: 0, l: 'Авто' }, { v: 1, l: 'Гибкий' }], cl.mode,
      { action: 'climate.mode' }, { hint: '«Авто» сам управляет обдувом, вентилятором, AC и рециркуляцией. «Гибкий» берёт их из настроек ниже.' });
    html += '<div class="card"><div class="card-head"><h2>Термостат</h2></div>' + modeHtml +
      (cl.enabled ? '' : '<div class="card-foot">Автоклимат сейчас выключен — настройки применятся при включении.</div>') +
    '</div>';

    // Общие настройки
    var common = '';
    common += selectField('Точность поддержания', [
      { v: 0.3, l: '±0.3 °C' }, { v: 0.5, l: '±0.5 °C' }, { v: 1, l: '±1.0 °C' }
    ], cl.tolerance, { action: 'climate.set', key: 'tolerance' }, 'Гистерезис вокруг целевой температуры');
    common += selectField('Порог быстрого режима', [
      { v: 2, l: '2.0 °C' }, { v: 3, l: '3.0 °C' }, { v: 4, l: '4.0 °C' }, { v: 5, l: '5.0 °C' }
    ], cl.boostDelta, { action: 'climate.set', key: 'boostDelta' }, 'Разница с целью, при которой включается быстрый нагрев или охлаждение');
    var offOpts = []; for (var d = 17; d <= 27; d++) offOpts.push({ v: d, l: String(d) });
    common += selectField('Печка «выкл» (холодный обдув)', offOpts, cl.dialOff,
      { action: 'climate.set', key: 'dialOff' }, 'Цифра климата, при которой печка не греет');
    var maxOpts = []; for (var m = 26; m <= 32; m++) maxOpts.push({ v: m, l: String(m) });
    common += selectField('Печка «максимум»', maxOpts, cl.dialMax,
      { action: 'climate.set', key: 'dialMax' }, 'Цифра климата для максимального нагрева');
    common += selectField('При достижении цели', [
      { v: 0, l: 'Держать температуру' }, { v: 1, l: 'Снижать печку на 1' },
      { v: 2, l: 'Снижать печку на 2' }, { v: 3, l: 'Выключить печку' }
    ], cl.holdAction, { action: 'climate.set', key: 'holdAction' });
    html += '<div class="card"><div class="card-head"><h2>Общие настройки</h2></div>' + common + '</div>';

    // Гибкий режим
    var flex = '';
    var ventOpts = [
      { v: 0, l: 'Авто' }, { v: 1, l: 'Лицо' }, { v: 2, l: 'Ноги' }, { v: 3, l: 'Лицо + ноги' },
      { v: 4, l: 'Стекло' }, { v: 6, l: 'Ноги + стекло' },
      { v: 7, l: 'Цикл: лицо+ноги ↔ стекло+ноги (2 мин)' }, { v: 8, l: 'Ручной (не управлять)' }
    ];
    flex += selectField('Обдув при быстром нагреве', ventOpts, cl.flexVent,
      { action: 'climate.set', key: 'flexVent' }, 'Куда дует в фазах быстрого и плавного нагрева/охлаждения');
    flex += selectField('Обдув при поддержании', ventOpts, cl.flexVentHold,
      { action: 'climate.set', key: 'flexVentHold' }, 'Куда дует после выхода на целевую температуру');
    flex += selectField('Вентилятор в «Гибком»', [
      { v: 0, l: 'Авто' }, { v: 1, l: '1' }, { v: 2, l: '2' }, { v: 3, l: '3' },
      { v: 4, l: '4' }, { v: 5, l: '5' }, { v: 6, l: '6' }, { v: 7, l: '7' }
    ], cl.flexFan, { action: 'climate.set', key: 'flexFan' }, 'Скорость вентилятора в гибком режиме');
    flex += selectField('Вентилятор быстрого режима', [
      { v: 4, l: '4' }, { v: 5, l: '5' }, { v: 6, l: '6' }, { v: 7, l: '7' }
    ], cl.boostFan, { action: 'climate.set', key: 'boostFan' });
    flex += sw('Запретить охлаждение салона', 'Зимний режим: при перегреве печка выключается, AC не охлаждает салон',
      !!cl.noCooling, { action: 'climate.set', key: 'noCooling' });
    flex += selectField('AC', [
      { v: 0, l: 'Авто' }, { v: 1, l: 'Всегда включён' }, { v: 2, l: 'Всегда выключен' }
    ], cl.acMode, { action: 'climate.set', key: 'acMode' }, 'Авто — по влажности и обдуву стекла');
    flex += selectField('Рециркуляция', [
      { v: 0, l: 'Авто' }, { v: 1, l: 'Всегда включена' }, { v: 2, l: 'Полностью выключить' }
    ], cl.recircMode, { action: 'climate.set', key: 'recircMode' }, '«Полностью выключить» принудительно удерживает рециркуляцию выключенной');
    var humAcOpts = []; for (var h = 45; h <= 80; h += 5) humAcOpts.push({ v: h, l: h + ' %' });
    flex += selectField('Влажность для AC', humAcOpts, cl.humidityAc, { action: 'climate.set', key: 'humidityAc' });
    var humRecOpts = []; for (var hr = 40; hr <= 70; hr += 5) humRecOpts.push({ v: hr, l: hr + ' %' });
    flex += selectField('Влажность для рециркуляции', humRecOpts, cl.humidityRecirc, { action: 'climate.set', key: 'humidityRecirc' });
    flex += selectField('Проветривание при рециркуляции', [
      { v: 0, l: 'Выкл' }, { v: 5, l: '5 мин' }, { v: 10, l: '10 мин' }, { v: 15, l: '15 мин' }, { v: 20, l: '20 мин' }
    ], cl.freshMin, { action: 'climate.set', key: 'freshMin' });
    html += '<div class="card"><div class="card-head"><h2>Гибкий режим</h2><span class="meta">' +
      (cl.mode === 1 ? 'активен' : 'выберите «Гибкий»') + '</span></div>' + flex + '</div>';

    return html;
  }

  // ------------------------------------------------------------ widgets

  function renderWidgets() {
    var w = W(), g = WG(), clock = w.clock || {}, speed = w.speed || {};
    var html = '';

    var mainSw = '';
    mainSw += sw('Закрепить виджеты', 'Запретить перетаскивание overlay-виджетов', !!g.overlayLock, { action: 'widget.global', key: 'overlayLock' });
    mainSw += sw('Общий размер для всех', 'Один размер для всех overlay-виджетов', !!g.globalSize, { action: 'widget.global', key: 'globalSize' });
    mainSw += rangeField('Общий размер', 50, 300, 5, g.globalSizePct, { action: 'widget.global', key: 'globalSizePct' }, '%');
    mainSw += sw('Заголовки виджетов', '', !!g.titles, { action: 'widget.global', key: 'titles' });
    mainSw += sw('Рамка карточек', '', !!g.cardBorder, { action: 'widget.global', key: 'cardBorder' });
    mainSw += sw('Рамка кнопок', '', !!g.buttonBorder, { action: 'widget.global', key: 'buttonBorder' });
    mainSw += sw('Яркий акцент', '', !!g.accentBoost, { action: 'widget.global', key: 'accentBoost' });
    mainSw += rangeField('Фон виджетов', 0, 100, 5, g.bgOpacity, { action: 'widget.global', key: 'bgOpacity' }, '%');
    mainSw += selectField('Расстановка виджетов', [
      { v: 0, l: 'Свободно' }, { v: 1, l: 'К углам' }, { v: 2, l: 'По сетке' }, { v: 3, l: 'К виджетам' }
    ], g.placement, { action: 'widget.global', key: 'placement' }, '«К виджетам» выравнивает соседние виджеты по краю или ячейке');
    mainSw += sw('Выключать ГУ без подтверждения', 'Кнопка выключения в виджете мощности', !!g.powerOffNoConfirm, { action: 'widget.global', key: 'powerOffNoConfirm' });
    mainSw += sw('Кнопки направления обдува', '', !!g.ventDirectionButtons, { action: 'widget.global', key: 'ventDirectionButtons' });

    html += '<div class="card"><div class="card-head"><h2>Overlay-виджеты</h2>' +
      '<span class="badge ' + (g.running ? 'ok' : '') + '">' + (g.running ? 'сервис работает' : 'сервис остановлен') + '</span></div>' +
      mainSw +
      '<div class="card-foot">Виджеты рисуются поверх рабочего стола и скрываются при открытии приложений. Изменения применяются сразу.</div>' +
      '</div>';

    // Часы
    var clockHtml = '';
    clockHtml += selectField('Шрифт часов', [{ v: 0, l: 'Классический' }, { v: 1, l: 'Узкий' }], clock.font,
      { action: 'widget.global', key: 'clockFont' });
    clockHtml += selectField('Цвет часов', [{ v: 0, l: 'Авто' }, { v: 1, l: 'Белый' }, { v: 2, l: 'Чёрный' }], clock.color,
      { action: 'widget.global', key: 'clockColor' });
    clockHtml += sw('Показывать дату', 'Под временем', !!clock.date, { action: 'widget.global', key: 'clockDate' });
    clockHtml += sw('Показывать секунды', '', !!clock.seconds, { action: 'widget.global', key: 'clockSeconds' });

    // Спидометр
    var speedHtml = '';
    speedHtml += seg('Отображение', [{ v: 0, l: 'Цифровой' }, { v: 1, l: 'Стрелочный' }], speed.mode,
      { action: 'widget.global', key: 'speedMode' });
    speedHtml += seg('Размер в ячейках', [{ v: 2, l: '2×2' }, { v: 3, l: '3×3' }, { v: 4, l: '4×4' }], speed.cells,
      { action: 'widget.global', key: 'speedCells' });
    speedHtml += selectField('Цвет', [{ v: 0, l: 'Авто' }, { v: 1, l: 'Чёрный' }, { v: 2, l: 'Синий' }], speed.color,
      { action: 'widget.global', key: 'speedColor' });
    speedHtml += rangeField('Размер спидометра', 50, 300, 5, speed.size, { action: 'widget.set', key: 'speed', prop: 'size' }, '%');
    speedHtml += sw('Фон', 'Полупрозрачная карточка под спидометром', !!speed.background, { action: 'widget.global', key: 'speedBackground' });
    speedHtml += sw('Пробег поездки вместо цифр', '', !!speed.showTrip, { action: 'widget.global', key: 'speedShowTrip' });
    speedHtml += sw('Показывать на экране блокировки', '', !!speed.onLockScreen, { action: 'widget.global', key: 'speedOnLockScreen' });

    // Климат-иконки и стекло
    var lookHtml = '';
    lookHtml += selectField('Стиль иконок климата', [
      { v: 'FLYME_FILLED', l: 'Flyme (заполненные)' }, { v: 'OUTLINE', l: 'Контурные' },
      { v: 'STANDARD', l: 'Стандартные' }, { v: 'THIN', l: 'Тонкие' },
      { v: 'CHROME_THIN', l: 'Тонкие хромированные' }, { v: 'CHROME', l: 'Хромированные' }
    ], g.iconStyle, { action: 'widget.global', key: 'iconStyle' });
    lookHtml += sw('Подписи к иконкам климата', '', !!g.iconLabels, { action: 'widget.global', key: 'iconLabels' });
    lookHtml += sw('Подгонять размеры климата', 'Подгонять виджеты климата под размер плитки', !!g.climateFitSizes, { action: 'widget.global', key: 'climateFitSizes' });
    lookHtml += sw('Показывать рециркуляцию', 'Кнопка рециркуляции в климат-виджетах', !!g.showVentRecirc, { action: 'widget.global', key: 'showVentRecirc' });
    lookHtml += sw('Отопление в одну строку', '', !!g.heatingSingleRow, { action: 'widget.global', key: 'heatingSingleRow' });
    lookHtml += sw('Скрывать «макс. обдув»', '', !!g.heatingHideMaxAir, { action: 'widget.global', key: 'heatingHideMaxAir' });
    lookHtml += rangeField('Размер стеклянных виджетов', 50, 300, 5, g.glassSizePct, { action: 'widget.global', key: 'glassSizePct' }, '%');
    lookHtml += rangeField('Размер иконок стекла', 80, 150, 5, g.glassIconSizePct, { action: 'widget.global', key: 'glassIconSizePct' }, '%');

    html += '<div class="card"><div class="card-head"><h2>Оформление и настройки</h2></div>' +
      group('wg-clock', 'Часы', clockHtml) +
      group('wg-speed', 'Спидометр', speedHtml) +
      group('wg-look', 'Климат, иконки и стекло', lookHtml) +
      '</div>';

    // Список overlay-виджетов
    var items = w.items || [];
    var list = '';
    for (var i = 0; i < items.length; i++) {
      list += renderWidgetItem(items[i], g);
    }
    html += '<div class="card"><div class="card-head"><h2>Виджеты</h2><span class="meta">' + items.length + ' шт.</span></div>' +
      '<div class="wrap">' + list + '</div></div>';

    return html;
  }

  function renderWidgetItem(w, g) {
    var open = openWidgets.has(w.key);
    var html = '<div class="widget-card"><div class="widget-head">' +
      '<span class="w-name">' + esc(w.label) + '</span>' +
      '<button type="button" class="w-gear" data-widget-toggle="' + esc(w.key) + '" aria-expanded="' + open +
        '" title="Настройки" aria-label="Настройки ' + esc(w.label) + '">' + ic('sliders') + '</button>' +
      '<input type="checkbox" class="switch" data-bind="' + bind({ action: 'widget.toggle', key: w.key }) + '"' +
        (w.enabled ? ' checked' : '') + ' aria-label="' + esc(w.label) + '"></div>';
    if (!open) return html + '</div>';

    var s = '<div class="widget-settings">';
    if (w.alt) {
      s += seg('Формат', [{ v: false, l: w.primaryLabel || 'Обычный' }, { v: true, l: w.altLabel || 'Альтернативный' }],
        !!w.useAlt, { action: 'widget.variant', key: w.key });
    }
    var sizeLabel = w.key === 'speed' ? 'Размер спидометра' : 'Размер';
    s += rangeField(sizeLabel, w.sizeMin, w.sizeMax, 5, w.size, { action: 'widget.set', key: w.key, prop: 'size' }, '%');
    if (g.globalSize && w.override > 0) {
      s += '<div class="btn-row" style="margin-top:4px;margin-bottom:6px">' +
        actionBtn('Авто (общий размер)', { action: 'widget.set', key: w.key, prop: 'sizeAuto' }) + '</div>';
    }
    s += rangeField('Прозрачность', 0, 100, 5, w.alpha, { action: 'widget.set', key: w.key, prop: 'alpha' }, '%');
    s += sw('Поверх приложений', 'Не скрывать при открытии других приложений', !!w.pinned, { action: 'widget.set', key: w.key, prop: 'pinned' });
    if (w.hasVertical) {
      s += sw('Вертикальный формат 1×3', '', !!w.vertical, { action: 'widget.set', key: w.key, prop: 'vertical' });
    }
    if (w.hasWideTemp && !w.vertical) {
      s += sw('Широкая плитка температуры', '', !!w.wideTemp, { action: 'widget.set', key: w.key, prop: 'wideTemp' });
    }
    if (w.hasCells) {
      s += selectField('Разбивка', [
        { v: 'DEFAULT', l: 'По умолчанию' }, { v: 'ROW', l: 'В ряд' }, { v: 'COLUMN', l: 'Столбцом' }
      ], w.cells, { action: 'widget.set', key: w.key, prop: 'cells' });
    }
    if (w.standalone) {
      s += sw('Подписи к иконкам', '', !!w.iconLabels, { action: 'widget.set', key: w.key, prop: 'iconLabels' });
      s += rangeField('Размер иконок', 80, 150, 5, w.iconSizePct, { action: 'widget.set', key: w.key, prop: 'iconSize' }, '%');
    }
    s += '</div>';
    return html + s + '</div>';
  }

  // ------------------------------------------------------------ car

  function renderCar() {
    var c = C(), cs = CS(), sound = cs.engineSound || {}, patches = cs.patches || {};
    var html = '';
    var parked = c.gearLabel === 'P';
    var gearNote = parked ? 'Текущий режим: ' + (c.driveLabel || '—') + ' · рекуперация: ' + (c.regenLabel || '—')
      : 'Переключение доступно только на передаче P (сейчас ' + (c.gearLabel || '—') + ')';

    var driveHtml = seg('Режим движения', [{ v: 0, l: 'Эко' }, { v: 1, l: 'Комфорт' }, { v: 2, l: 'Спорт' }],
      c.drive, { action: 'car.drive' }, { disabled: !parked });
    driveHtml += seg('Рекуперация', [{ v: 0, l: 'Слабая' }, { v: 1, l: 'Средняя' }, { v: 2, l: 'Сильная' }],
      c.regen, { action: 'car.regen' }, { disabled: !parked });
    driveHtml += '<div class="card-foot">' + esc(gearNote) + '</div>';
    driveHtml += sw('Удерживать режим', 'Возвращать выбранный режим после загрузки, пробуждения и смены передачи', !!cs.autoApply,
      { action: 'car.set', key: 'autoApply' });
    var savedDrive = cs.savedDrive === 0 ? 'Эко' : cs.savedDrive === 1 ? 'Комфорт' : cs.savedDrive === 2 ? 'Спорт' : '—';
    var savedRegen = cs.savedRegen === 0 ? 'Слабая' : cs.savedRegen === 1 ? 'Средняя' : cs.savedRegen === 2 ? 'Сильная' : '—';
    driveHtml += '<div class="card-foot">Сохранено для удержания: ' + esc(savedDrive + ' / ' + savedRegen) + '</div>';
    html += '<div class="card"><div class="card-head"><h2>Движение и рекуперация</h2></div>' + driveHtml + '</div>';

    // Комфорт и двери
    var comfort = '';
    comfort += sw('Автоблокировка дверей', 'Закрывать двери при начале движения', !!cs.speedAutoLock, { action: 'car.set', key: 'speedAutoLock' });
    comfort += sw('Автоблокировка экрана', 'Открывать экран блокировки, если экран давно не трогали', !!cs.autoLock, { action: 'car.set', key: 'autoLock' });
    comfort += selectField('Таймаут автоблокировки', [
      { v: 30, l: '30 секунд' }, { v: 60, l: '1 минута' }, { v: 300, l: '5 минут' }
    ], cs.autoLockTimeoutSec, { action: 'car.set', key: 'autoLockTimeoutSec' });
    comfort += sw('Поднимать дворники при запирании', 'Только на стоящей машине в положении P', !!cs.wipersOnLock, { action: 'car.set', key: 'wipersOnLock' });
    comfort += sw('Окна следуют за дверью', 'На стоянке опускать стекло открываемой двери до выбранного процента', !!cs.windowFollowDoor, { action: 'car.set', key: 'windowFollowDoor' });
    comfort += rangeField('Процент открытия стекла', 1, 100, 1, cs.windowFollowPercent, { action: 'car.set', key: 'windowFollowPercent' }, '%');
    comfort += sw('Противоположное стекло', 'Открывать стекло с противоположной стороны', !!cs.windowFollowOpposite, { action: 'car.set', key: 'windowFollowOpposite' });
    comfort += sw('Только передние двери', 'Реагировать только на передние двери', !!cs.windowFollowFrontOnly, { action: 'car.set', key: 'windowFollowFrontOnly' });
    comfort += sw('Восстанавливать обогревы', 'После загрузки и пробуждения возвращать обогрев руля и сидений', !!cs.comfortRestore, { action: 'car.set', key: 'comfortRestore' });
    comfort += sw('Статус-бар на экране блокировки', '', !!cs.lockStatusBar, { action: 'car.set', key: 'lockStatusBar' });
    comfort += sw('Нижняя панель на экране блокировки', '', !!cs.lockBottomBar, { action: 'car.set', key: 'lockBottomBar' });
    comfort += sw('Трек на экране блокировки', 'Название и исполнитель, пока что-то играет', !!cs.lockMusicTitle, { action: 'car.set', key: 'lockMusicTitle' });
    comfort += sw('Скрывать EX2ToolsIV', 'Иконка приложения скроется вместе с остальными', !!cs.hideSelf, { action: 'car.set', key: 'hideSelf' });
    comfort += '<div class="btn-row" style="margin-top:12px">' +
      actionBtn('Сервисное положение дворников', { action: 'car.action', name: 'wipersServicePosition' }) + '</div>';
    html += '<div class="card"><div class="card-head"><h2>Комфорт и двери</h2></div>' + comfort + '</div>';

    // Engine sound
    var es = '';
    es += sw('Engine Sound', 'Звук двигателя синтезируется офлайн по мощности и скорости', !!sound.enabled, { action: 'car.set', key: 'engineSoundEnabled' });
    es += selectField('Профиль', [
      { v: 0, l: 'V8' }, { v: 1, l: 'V12' }, { v: 2, l: 'GT3' }, { v: 3, l: 'Электро' }
    ], sound.profile, { action: 'car.set', key: 'engineSoundProfile' });
    es += rangeField('Громкость', 0, 100, 5, sound.volume, { action: 'car.set', key: 'engineSoundVolume' }, '%');
    html += '<div class="card"><div class="card-head"><h2>Engine Sound</h2></div>' + es + '</div>';

    // «Ещё» — подпункт внутри «Авто»
    var moreTiles = '';
    moreTiles += '<button type="button" class="tile-btn" data-tab-link="more">' +
      '<span class="tile-title">Экран, звук и интерфейс</span>' +
      '<span class="tile-sub">Громкость, яркость, Bluetooth, тема, плавающие кнопки</span></button>';
    moreTiles += '<button type="button" class="tile-btn" data-tab-link="more">' +
      '<span class="tile-title">Строка состояния</span>' +
      '<span class="tile-sub">Индикаторы, док, прозрачность, проверка</span></button>';
    moreTiles += '<button type="button" class="tile-btn" data-tab-link="more">' +
      '<span class="tile-title">Система и патчи</span>' +
      '<span class="tile-sub">RVC, цифровая температура, TTL 65, видеодрайвер…</span></button>';
    moreTiles += '<button type="button" class="tile-btn" data-tab-link="more">' +
      '<span class="tile-title">О системе</span>' +
      '<span class="tile-sub">Версия, адрес, новый QR-токен, остановка сервера</span></button>';
    html += '<div class="card"><div class="card-head"><h2>Ещё</h2>' +
      '<span class="badge info">подпункт</span></div>' +
      '<div class="tile-grid">' + moreTiles + '</div></div>';

    return html;
  }

  // ------------------------------------------------------------ trips

  function renderTrips() {
    var j = J();
    var trips = j.trips || [];
    var charges = j.charges || [];
    var html = '';

    // Активные сессии
    if (j.liveTrip) {
      html += '<div class="card tight"><div class="card-head"><h2>Идёт поездка</h2>' +
        '<span class="badge ok">запись</span></div>' +
        '<div class="kv-list">' +
          kv('Пробег', fmt(j.liveTrip.km, 1, ' км')) +
          kv('Максимальная скорость', fmt0(j.liveTrip.maxKmh, ' км/ч')) +
          kv('Начало', fmtDate(j.liveTrip.startMs)) +
        '</div></div>';
    }
    if (j.liveCharge) {
      var lc = j.liveCharge;
      html += '<div class="card tight"><div class="card-head"><h2>Идёт зарядка</h2>' +
        '<span class="badge info">' + (lc.estimated ? 'оценка' : 'запись') + '</span></div>' +
        '<div class="kv-list">' +
          kv('Мощность', fmt(lc.powerKw, 1, ' кВт')) +
          kv('Добавлено', fmt(lc.addedKwh, 2, ' кВт·ч')) +
          kv('Заряд', fmt(lc.socStart, 0, '%') + ' → ' + fmt(lc.socNow, 0, '%')) +
          kv('Цель', fmt(lc.targetPercent, 0, '%')) +
          kv('Начало', fmtDate(lc.startMs)) +
        '</div></div>';
    }

    // Сводка
    var km = 0, tripKwh = 0, tripSec = 0, added = 0, chargeSec = 0;
    trips.forEach(function (t) {
      km += Number(t.km) || 0;
      tripKwh += Number(t.kwh) || 0;
      tripSec += Math.max(0, (Number(t.endMs) || 0) - (Number(t.startMs) || 0));
    });
    charges.forEach(function (ch) {
      added += Number(ch.addedKwh) || 0;
      chargeSec += Math.max(0, (Number(ch.endMs) || 0) - (Number(ch.startMs) || 0));
    });
    var price = num(j.price);
    html += '<div class="card"><div class="card-head"><h2>Журнал</h2>' +
      '<span class="badge ' + (j.record ? 'ok' : '') + '">' + (j.record ? 'запись включена' : 'запись выключена') + '</span></div>' +
      '<div class="hero-stats" style="margin:0 -15px 0;border-top:0;border-bottom:1px solid var(--line)">' +
        '<div><strong>' + trips.length + '</strong><span>Поездок</span></div>' +
        '<div><strong>' + fmt(km, 0, ' км') + '</strong><span>Пробег</span></div>' +
        '<div><strong>' + fmt(tripKwh, 1, ' кВт·ч') + '</strong><span>Расход</span></div>' +
        '<div><strong>' + charges.length + '</strong><span>Зарядок</span></div>' +
      '</div>' +
      '<div class="card-foot">' +
        'В поездках: ' + fmtDur(tripSec) + ' за рулём' +
        (chargeSec > 0 || added > 0 ? '<br>В зарядках: ' + fmt(added, 1, ' кВт·ч') + ' за ' + fmtDur(chargeSec) +
          (price != null && price > 0 ? ' · ≈ ' + fmt(added * price, 0, ' ₽') : '') : '') +
        (price != null ? '<br>Цена за кВт·ч: ' + fmt(price, 2, ' ₽') : '') +
      '</div></div>';

    // Настройки журнала
    var jr = '';
    jr += sw('Записывать поездки и зарядки', 'Фоновый журнал поездок и сессий зарядки', !!j.record, { action: 'journey.set', key: 'record' });
    jr += sw('Сохранять маршруты', 'Хранить трек поездки', !!j.saveRoutes, { action: 'journey.set', key: 'saveRoutes' });
    jr += '<div class="field"><label class="field-label"><span>Цена за кВт·ч, ₽</span></label>' +
      '<input class="num-input" type="number" min="0" step="0.5" value="' + (price == null ? 0 : price) +
      '" data-bind="' + bind({ action: 'journey.set', key: 'price' }) + '"></div>';
    html += '<div class="card"><div class="card-head"><h2>Настройки журнала</h2></div>' + jr + '</div>';

    // Поездки
    html += '<div class="card"><div class="card-head"><h2>Поездки</h2><span class="meta">' + trips.length + ' шт.</span></div>' +
      renderTripList(j) +
      '<div class="btn-row">' +
      actionBtn('Очистить поездки', { action: 'journey.set', key: 'clearTrips' },
        { confirmKey: 'clearTrips', cls: 'secondary-btn danger', disabled: !trips.length }) +
      '</div></div>';

    // Зарядки
    html += '<div class="card"><div class="card-head"><h2>Зарядки</h2><span class="meta">' + charges.length + ' шт.</span></div>' +
      renderChargeList(j) +
      '<div class="btn-row">' +
      actionBtn('Очистить зарядки', { action: 'journey.set', key: 'clearCharges' },
        { confirmKey: 'clearCharges', cls: 'secondary-btn danger', disabled: !charges.length }) +
      '</div></div>';

    return html;
  }

  // ------------------------------------------------------------ more

  var STATUS_LABELS = {
    temp: 'Температура снаружи', trip: 'Пробег с последнего сброса', aux12v: 'Напряжение 12 В',
    cpu: 'Процессор (CPU)', brightness: 'Яркость экрана', wifi: 'Wi‑Fi', battery: 'Заряд ВВБ',
    total: 'Общий пробег', overlay: 'Иконка скрытия виджетов', split: 'Разделение экрана'
  };

  function renderMore() {
    var sy = SY(), cs = CS(), patches = cs.patches || {};
    var html = '<div class="btn-row" style="margin:0">' +
      '<button type="button" class="secondary-btn" data-tab-link="car">← Назад в «Авто»</button></div>';
    var vol = num(sy.volume);
    var bright = num(sy.brightness);

    // Экран и звук
    var av = '';
    av += '<div class="field"><div class="field-label"><span>Громкость</span><output>' + (vol == null ? '—' : vol + '%') + '</output></div>' +
      '<input type="range" min="0" max="100" step="5" value="' + (vol == null ? 0 : vol) + '" style="' + rangeStyle(vol == null ? 0 : vol, 0, 100) + '" data-bind="' + bind({ action: 'system.set', key: 'volume' }) + '" data-unit="%"></div>';
    av += '<div class="btn-row" style="margin-top:6px">' +
      actionBtn('Громкость −', { action: 'system.set', key: 'volumeStep', value: -5 }) +
      actionBtn('Громкость +', { action: 'system.set', key: 'volumeStep', value: 5 }) + '</div>';
    av += sw('Без звука', '', !!sy.muted, { action: 'system.set', key: 'mute' });
    av += '<div class="field"><div class="field-label"><span>Яркость экрана</span><output>' + (bright == null ? '—' : bright + '%') + '</output></div>' +
      '<input type="range" min="0" max="100" step="5" value="' + (bright == null ? 0 : bright) + '" style="' + rangeStyle(bright == null ? 0 : bright, 0, 100) + '" data-bind="' + bind({ action: 'system.set', key: 'brightness' }) + '" data-unit="%"></div>';
    av += sw('Bluetooth', '', !!sy.bluetooth, { action: 'system.set', key: 'bluetooth' });
    av += seg('Тема приложения на ГУ', [{ v: 0, l: 'Системная' }, { v: 1, l: 'Светлая' }, { v: 2, l: 'Тёмная' }],
      sy.themeMode, { action: 'system.set', key: 'themeMode' });
    html += '<div class="card"><div class="card-head"><h2>Экран и звук</h2></div>' + av + '</div>';

    // Интерфейс
    var ui = '';
    ui += sw('Вкладка «Климат»', 'Показывать вкладку климата в приложении на ГУ', !!sy.climateUiVisible, { action: 'system.set', key: 'climateUiVisible' });
    ui += sw('Вкладка «Сценарии»', '', !!sy.scenariosVisible, { action: 'system.set', key: 'scenariosVisible' });
    ui += sw('Плавающая кнопка скриншота', '', !!sy.screenshotButton, { action: 'system.set', key: 'screenshotButton' });
    ui += sw('Плавающая кнопка задач', '', !!sy.taskButton, { action: 'system.set', key: 'taskButton' });
    ui += sw('Быстрый отклик виджетов', '', !!sy.fastWidgetResponse, { action: 'system.set', key: 'fastWidgetResponse' });
    ui += '<div class="tile-grid" style="margin-top:12px">' +
      tile('Очистка экрана', sy.screenCleanSeconds + ' сек', { action: 'system.action', name: 'screenClean' }, { ico: 'clean' }) +
      tile(sy.splitActive ? 'Свернуть 2 экрана' : '2 экрана', 'Разделение экрана', { action: 'system.action', name: 'splitPanel' }, { ico: 'split', pressed: !!sy.splitActive }) +
      tile('Блокировка', 'Экран блокировки', { action: 'system.action', name: 'lock' }, { ico: 'lock' }) +
      tile('Скриншот', 'Снимок экрана ГУ', { action: 'system.action', name: 'screenshot' }, { ico: 'camera' }) +
      '</div>';
    html += '<div class="card"><div class="card-head"><h2>Интерфейс и быстрые действия</h2></div>' + ui + '</div>';

    // Статус-бар
    var sb = '';
    var statuses = sy.statuses || [];
    for (var i = 0; i < statuses.length; i++) {
      var st = statuses[i];
      sb += sw(STATUS_LABELS[st.key] || st.key, '', !!st.enabled, { action: 'system.status', key: st.key });
    }
    sb += sw('Дата', '', !!sy.statusDate, { action: 'system.set', key: 'statusDate' });
    sb += sw('Wi‑Fi включать при загрузке', '', !!sy.statusWifiAutoOnBoot, { action: 'system.set', key: 'statusWifiAutoOnBoot' });
    sb += sw('Заряд ВВБ с десятыми', '', !!sy.statusBatteryTenths, { action: 'system.set', key: 'statusBatteryTenths' });
    sb += sw('Панель быстрых кнопок', 'Док в строке состояния', !!sy.statusDockEnabled, { action: 'system.set', key: 'statusDockEnabled' });
    sb += rangeField('Ячеек в доке', 1, 8, 1, sy.statusDockSlots, { action: 'system.set', key: 'statusDockSlots' });
    sb += rangeField('Прозрачность статус-бара', 0, 100, 5, sy.statusBarAlpha, { action: 'system.set', key: 'statusBarAlpha' }, '%');
    sb += '<div class="btn-row" style="margin-top:12px">' +
      actionBtn('Проверить индикаторы', { action: 'system.set', key: 'statusTest' }) + '</div>';
    html += '<div class="card"><div class="card-head"><h2>Строка состояния</h2></div>' + sb + '</div>';

    // Патчи и моды
    var pt = '';
    pt += sw('Затемнить экран заднего хода', 'RVC: чёрный фон камеры (bind-mount, /system не меняется)', !!patches.rvcBlack,
      { action: 'patch.set', key: 'rvcBlack' }, false);
    pt += sw('Цифровая температура', 'Цифры вместо ползунка температуры в климате и на панели', !!patches.hvacDigital,
      { action: 'patch.set', key: 'hvacDigital' });
    pt += sw('TTL 65', 'Фиксирует исходящий TTL 65 для IPv4 и IPv6', !!patches.ttl65, { action: 'patch.set', key: 'ttl65' });
    pt += sw('Видеодрайвер', 'Подмена /vendor/lib/libvcodecdrv.so через bind-mount (vcodec642)', !!patches.videoDriver,
      { action: 'patch.set', key: 'videoDriver' });
    pt += sw('Фикс вылетов навигатора', 'Включать при проблемах с навигаторами; действует до перезагрузки', !!patches.navFix, { action: 'patch.set', key: 'navFix' });
    pt += sw('Медиамост', 'Название, исполнитель и обложка в щитке; кнопки руля для сторонних плееров', !!patches.mediaBridge, { action: 'patch.set', key: 'mediaBridge' });
    pt += sw('Скрывать сообщение кнопки микрофона', 'Убирает «Подключите телефон по USB» от CarPlay/Android Auto', !!patches.hideMicToast, { action: 'patch.set', key: 'hideMicToast' });
    pt += sw('Скрывать иконку USB', 'Убирает штатную иконку USB из статус-бара', !!patches.hideUsbIcon, { action: 'patch.set', key: 'hideUsbIcon' });
    pt += sw('Скрывать статус-бар во время звонка', '', !!patches.hideStatusIconsDuringCall, { action: 'patch.set', key: 'hideStatusIconsDuringCall' });
    if (patches.rvcMessage) pt += '<div class="card-foot">RVC: ' + esc(patches.rvcMessage) + '</div>';
    if (patches.hvacMessage) pt += '<div class="card-foot">Климат: ' + esc(patches.hvacMessage) + '</div>';
    if (patches.videoMessage) pt += '<div class="card-foot">Видео: ' + esc(patches.videoMessage) + '</div>';
    pt += '<div class="card-foot">Патчи применяются в фоне (bind-mount, без изменения /system и /vendor). После перезагрузки включаются автоматически, если тумблер остаётся включённым.</div>';
    html += '<div class="card"><div class="card-head"><h2>Система и патчи</h2></div>' + pt + '</div>';

    // О системе
    var srv = state.server || {};
    var about = '<dl class="kv-list">' +
      kv('Версия', srv.version || '—') +
      kv('Android', srv.android || '—') +
      kv('Адрес', srv.url || '—') +
      kv('Порт', srv.port != null ? String(srv.port) : '—') +
      kv('Сервер', srv.running ? 'работает' : 'остановлен') +
      '</dl>';
    about += '<div class="card-foot">PWA работает только в локальной сети с ГУ. Токен хранится только на этом телефоне; при перевыпуске QR старые подключения перестают работать.</div>';
    about += '<div class="btn-row">' +
      actionBtn('Новый QR-токен', { action: 'system.action', name: 'regenToken' }, { confirmKey: 'regenToken' }) +
      actionBtn('Остановить сервер', { action: 'system.action', name: 'stopServer' }, { confirmKey: 'stopServer', cls: 'secondary-btn danger' }) +
      '</div>';
    html += '<div class="card"><div class="card-head"><h2>О системе</h2></div>' + about + '</div>';

    return html;
  }

  function renderTripList(j) {
    var trips = (j.trips || []).slice().reverse();
    if (!trips.length) return '<div class="empty">Поездок пока нет</div>';
    return '<div class="list">' + trips.map(function (t) {
      return '<div class="list-row"><div><b>' + esc(fmtDate(t.startMs)) + ' · ' + fmt(t.km, 1, ' км') + '</b>' +
        '<span class="meta">' + fmtDur((t.endMs || 0) - (t.startMs || 0)) + ' · ср. ' + fmt0(t.avgKmh, ' км/ч') +
        ' · макс ' + fmt0(t.maxKmh, ' км/ч') + '</span></div>' +
        '<div class="right"><b>' + fmt(t.kwh, 1, ' кВт·ч') + '</b><span class="meta">' +
        (t.socStart != null && t.socEnd != null ? t.socStart + '→' + t.socEnd + '%' : '') + '</span></div></div>';
    }).join('') + '</div>';
  }

  function renderChargeList(j) {
    var charges = (j.charges || []).slice().reverse();
    if (!charges.length) return '<div class="empty">Зарядок пока нет</div>';
    return '<div class="list">' + charges.map(function (ch) {
      return '<div class="list-row"><div><b>' + esc(fmtDate(ch.startMs)) + ' · +' + fmt(ch.addedKwh, 2, ' кВт·ч') + '</b>' +
        '<span class="meta">' + fmtDur((ch.endMs || 0) - (ch.startMs || 0)) + ' · ср. ' + fmt(ch.powerKw, 1, ' кВт') +
        ' · пик ' + fmt(ch.peakKw, 1, ' кВт') + '</span></div>' +
        '<div class="right"><b>' + (ch.socStart != null ? ch.socStart + '→' + (ch.socNow != null ? ch.socNow : '?') + '%' : '—') + '</b>' +
        '<span class="meta">' + (ch.estimated ? 'оценка' : '') + '</span></div></div>';
    }).join('') + '</div>';
  }

  // ------------------------------------------------------------ events

  document.addEventListener('click', function (ev) {
    var nav = ev.target.closest ? ev.target.closest('.nav-btn') : null;
    if (nav) {
      setTab(nav.dataset.tab);
      return;
    }
    var link = ev.target.closest ? ev.target.closest('[data-tab-link]') : null;
    if (link) {
      setTab(link.dataset.tabLink);
      return;
    }
    var summary = ev.target.closest ? ev.target.closest('details.group > summary') : null;
    if (summary) {
      var det = summary.parentElement;
      setTimeout(function () {
        if (!det || !det.dataset) return;
        if (det.open) openGroups.add(det.dataset.group);
        else openGroups.delete(det.dataset.group);
      }, 30);
      return;
    }
    var gearBtn = ev.target.closest ? ev.target.closest('[data-widget-toggle]') : null;
    if (gearBtn) {
      var key = gearBtn.dataset.widgetToggle;
      if (openWidgets.has(key)) openWidgets.delete(key);
      else openWidgets.add(key);
      interactingUntil = 0;
      render(true);
      return;
    }
    var b = ev.target.closest ? ev.target.closest('[data-act]') : null;
    if (!b || b.disabled) return;
    var idx = Number(b.dataset.act);
    var payload = actions[idx];
    if (!payload) return;
    if (payload.action === 'noop') return;
    if (b.dataset.confirm) {
      var ckey = b.dataset.confirm;
      var now = Date.now();
      if (!confirmArmed || confirmArmed.key !== ckey || now - confirmArmed.at > 4000) {
        confirmArmed = { key: ckey, at: now };
        b.dataset.confirming = '1';
        if (payload.action === 'system.action' && payload.name === 'stopServer') {
          toast('Нажмите ещё раз, чтобы остановить сервер', 'warn');
        } else {
          toast('Нажмите ещё раз для подтверждения', 'warn');
        }
        setTimeout(function () {
          if (b && b.isConnected) delete b.dataset.confirming;
          if (confirmArmed && confirmArmed.key === ckey && Date.now() - confirmArmed.at >= 3900) confirmArmed = null;
        }, 4000);
        return;
      }
      confirmArmed = null;
      if (b.dataset) delete b.dataset.confirming;
    }
    interactingUntil = 0;
    post(payload);
  });

  contentEl.addEventListener('change', function (ev) {
    var el = ev.target;
    if (!el || !el.dataset || el.dataset.bind == null) return;
    var payload = bindings[Number(el.dataset.bind)];
    if (!payload) return;
    var value;
    if (el.type === 'checkbox') value = el.checked;
    else if (el.type === 'range' || el.type === 'number') value = Number(el.value);
    else value = el.value;
    interactingUntil = 0;
    post(Object.assign({}, payload, { value: value }));
    setTimeout(function () { try { el.blur(); } catch (e) { /* ignore */ } }, 0);
  });

  contentEl.addEventListener('input', function (ev) {
    var el = ev.target;
    if (el && el.type === 'range' && el.dataset && el.dataset.bind != null) {
      interactingUntil = Date.now() + 1500;
      var min = Number(el.min || 0), max = Number(el.max || 100), val = Number(el.value);
      el.style.setProperty('--pct', Math.max(0, Math.min(100, max > min ? ((val - min) / (max - min)) * 100 : 0)) + '%');
      var field = el.closest('.field');
      var out = field ? field.querySelector('output') : null;
      if (out) out.textContent = el.value + (el.dataset.unit || '');
    }
  });

  document.addEventListener('visibilitychange', function () {
    if (!document.hidden && token && started) refresh();
  });

  // init
  function init() {
    applyScheme();
    readPairToken();
    var themeBtn = document.getElementById('themeBtn');
    if (themeBtn) themeBtn.addEventListener('click', cycleTheme);
    var refreshBtn = document.getElementById('refreshBtn');
    if (refreshBtn) refreshBtn.addEventListener('click', function () {
      refresh().then(function () { toast(offline ? 'Нет связи с ГУ' : 'Обновлено', offline ? 'warn' : 'ok'); });
    });
    var pairBtn = document.getElementById('pairBtn');
    if (pairBtn) pairBtn.addEventListener('click', connectFromInput);
    var pairInput = document.getElementById('pairInput');
    if (pairInput) pairInput.addEventListener('keydown', function (e) {
      if (e.key === 'Enter') connectFromInput();
    });
    if (token) {
      startApp();
    } else {
      showLock('');
    }
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
