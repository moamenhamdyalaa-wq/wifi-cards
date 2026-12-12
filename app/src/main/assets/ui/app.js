(function () {
  'use strict';

  var CHARSET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  var DURATIONS = [
    { v: '30m', l: '٣٠ دقيقة' }, { v: '1h', l: 'ساعة' }, { v: '3h', l: '٣ ساعات' },
    { v: '1d', l: 'يوم' }, { v: '1w', l: 'أسبوع' }, { v: '30d', l: 'شهر' }, { v: '', l: 'بدون' }
  ];
  var LIMITS = [
    { v: '', l: 'بدون' }, { v: '536870912', l: '500 ميجا' },
    { v: '1073741824', l: '1 جيجا' }, { v: '2147483648', l: '2 جيجا' }
  ];
  var PERPAGE = [4, 6, 8, 10, 12];

  var S = {
    settings: { host: '', user: 'admin', pass: '', mode: 'auto', scheme: 'http', restPort: 80, apiPort: 8728, ssid: '', perPage: 8, title: 'كروت الإنترنت', connected: false },
    cfg: null,
    conn: null,
    screen: 'connect',
    adv: false,
    sheet: false,
    batch: null,
    history: [],
    opts: {
      count: 20, userLen: 6, passLen: 6, prefix: '', profile: 'default', duration: '1d',
      bytes: '', comment: '', ssid: '', label: '', perPage: 8, title: 'كروت الإنترنت'
    }
  };

  // ------------------------------------------------------------- native bridge
  var pending = {};
  function ncall(op, payload) {
    return new Promise(function (resolve) {
      if (!window.Native || !window.Native.call) { resolve({ ok: false, error: 'الجسر مش جاهز' }); return; }
      var id = window.Native.call(op, JSON.stringify(payload || {}));
      pending[id] = resolve;
    });
  }
  window.nativeResult = function (id, json) {
    var cb = pending[id];
    if (!cb) return;
    delete pending[id];
    var o = {};
    try { o = JSON.parse(json); } catch (e) { o = { ok: false, error: 'رد غير مفهوم من التطبيق' }; }
    cb(o);
  };
  window.nativeProgress = function (done, total, name) {
    setProgress(done, total, name);
  };

  // ------------------------------------------------------------------ helpers
  function $(id) { return document.getElementById(id); }
  function val(id) { var e = $(id); return e ? e.value : ''; }
  function esc(s) {
    return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;')
      .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }
  function rand(len, cs) {
    var a = new Uint32Array(len);
    (window.crypto || window.msCrypto).getRandomValues(a);
    var s = '';
    for (var i = 0; i < len; i++) s += cs.charAt(a[i] % cs.length);
    return s;
  }
  function pad2(n) { return n < 10 ? '0' + n : '' + n; }
  function dateStr(ms) {
    var d = new Date(ms);
    return d.getFullYear() + '/' + pad2(d.getMonth() + 1) + '/' + pad2(d.getDate());
  }
  function durLabel(v) {
    for (var i = 0; i < DURATIONS.length; i++) if (DURATIONS[i].v === v) return DURATIONS[i].l;
    return v;
  }
  var toastTimer = null;
  function toast(msg, bad) {
    var t = $('toast');
    t.textContent = msg;
    t.className = 'toast show' + (bad ? ' bad' : '');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.className = 'toast' + (bad ? ' bad' : ''); }, 2600);
  }
  function overlay(title, sub) {
    $('ov-text').textContent = title;
    $('ov-sub').textContent = sub || '';
    $('ov-bar').style.width = '0%';
    $('overlay').classList.remove('hidden');
  }
  function hideOverlay() { $('overlay').classList.add('hidden'); }
  function setProgress(done, total, name) {
    if (!total) return;
    $('ov-bar').style.width = Math.round(done * 100 / total) + '%';
    $('ov-sub').textContent = done + ' / ' + total + (name ? ' · ' + name : '');
  }

  // ------------------------------------------------------------------- batch
  function makeCards(n) {
    var o = S.opts, cards = [], used = {};
    for (var i = 0; i < n; i++) {
      var u = '';
      do { u = (o.prefix || '') + rand(o.userLen, CHARSET); } while (used[u]);
      used[u] = 1;
      cards.push({ u: u, p: rand(o.passLen, CHARSET), ok: null, error: '' });
    }
    return cards;
  }

  function newBatch() {
    var o = S.opts;
    var label = (o.label || '').trim() || ('كروت ' + dateStr(Date.now()));
    return {
      id: '', createdAt: Date.now(), label: label,
      ssid: (o.ssid || S.settings.ssid || '').trim(),
      profile: o.profile || 'default',
      uptime: o.duration, uptimeLabel: durLabel(o.duration),
      bytes: o.bytes, comment: o.comment,
      mode: S.conn ? 'online' : 'offline',
      cards: makeCards(o.count)
    };
  }

  function autoBatch() { S.batch = newBatch(); }

  function regen() {
    var keep = {};
    if (S.batch) S.batch.cards.forEach(function (c) { if (c.ok === true) keep[c.u] = c; });
    S.batch = newBatch();
    // keep already-created cards of this session visible is confusing; a regen is a fresh batch
    render();
  }

  function cardComment() {
    var o = S.opts;
    var parts = [];
    if (o.comment) parts.push(o.comment);
    if (S.batch && S.batch.label) parts.push(S.batch.label);
    return parts.join(' ');
  }

  async function saveBatch() {
    if (!S.batch) return;
    var r = await ncall('history.save', { batch: S.batch });
    if (r.ok && r.id) S.batch.id = r.id;
  }

  // ------------------------------------------------------------------ screens
  function go(screen) {
    S.screen = screen;
    S.sheet = false;
    render();
  }

  function appbar(title, sub) {
    return '<div class="appbar">' +
      '<div class="logo"><svg viewBox="0 0 24 24"><path d="M12 3C7.8 3 4 4.6 1.2 7.2l1.5 1.9C5.2 6.7 8.5 5.3 12 5.3s6.8 1.4 9.3 3.8l1.5-1.9C20 4.6 16.2 3 12 3zm0 4.4c-2.9 0-5.6 1.1-7.6 2.9l1.6 1.8c1.6-1.4 3.7-2.3 6-2.3s4.4.9 6 2.3l1.6-1.8c-2-1.8-4.7-2.9-7.6-2.9zm0 4.4c-1.9 0-3.6.7-4.9 1.9l1.7 1.9c.9-.8 2-1.3 3.2-1.3s2.3.5 3.2 1.3l1.7-1.9c-1.3-1.2-3-1.9-4.9-1.9zm0 4.3c-.9 0-1.7.4-2.2 1l2.2 2.5 2.2-2.5c-.5-.6-1.3-1-2.2-1z"/></svg></div>' +
      '<div class="brand">' + esc(title) + (sub ? '<small>' + esc(sub) + '</small>' : '') + '</div>' +
      '<div class="spacer"></div></div>';
  }

  function connectScreen() {
    var s = S.settings;
    var modeChips = [['auto', 'تلقائي'], ['rest', 'REST (v7)'], ['api', 'API كلاسيكي']].map(function (m) {
      return '<button class="chip' + (s.mode === m[0] ? ' active' : '') + '" data-act="mode" data-v="' + m[0] + '">' + m[1] + '</button>';
    }).join('');
    var h = appbar('كروت الواي فاي', 'توليد كروت ضيوف للراوتر');
    h += '<div class="card">' +
      '<div class="h">اتصال بالراوتر</div>' +
      '<div class="sub">اكتب IP الراوتر، ونجرب نتصل ونتأكد إننا نقدر نضيف كروت.</div>' +
      '<label class="fl">IP الراوتر</label>' +
      '<input id="ip" class="ltr" type="text" inputmode="decimal" autocomplete="off" placeholder="192.168.88.1" value="' + esc(s.host) + '">' +
      '<div style="height:12px"></div>' +
      '<button class="btn primary" data-act="connect">اتصل</button>' +
      '<div id="connres"></div>' +
      '<button class="adv-toggle' + (S.adv ? ' open' : '') + '" data-act="adv">خيارات متقدمة <span class="ar">▾</span></button>' +
      '<div class="' + (S.adv ? '' : 'hidden') + '">' +
      '<label class="fl">اسم المستخدم</label><input id="usr" class="ltr" type="text" autocomplete="off" value="' + esc(s.user) + '">' +
      '<label class="fl">كلمة المرور (لو مفيش باسورد سيبها فاضية)</label><input id="pwd" class="ltr" type="password" autocomplete="off" value="' + esc(s.pass) + '">' +
      '<label class="fl">طريقة الاتصال</label><div class="chips">' + modeChips + '</div>' +
      '<div class="grid2" style="margin-top:10px">' +
      '<div><label class="fl">بورت REST</label><input id="rport" class="ltr" type="number" inputmode="numeric" value="' + s.restPort + '"></div>' +
      '<div><label class="fl">بورت API</label><input id="aport" class="ltr" type="number" inputmode="numeric" value="' + s.apiPort + '"></div>' +
      '</div>' +
      '<label class="fl">اتصال مشفّر (https)</label>' +
      '<div class="chips"><button class="chip' + (s.scheme === 'http' ? ' active' : '') + '" data-act="scheme" data-v="http">http</button>' +
      '<button class="chip' + (s.scheme === 'https' ? ' active' : '') + '" data-act="scheme" data-v="https">https</button></div>' +
      '</div>' +
      '<div class="hint">محتاجين اسم مستخدم وباسورد الراوتر عشان نقدر نضيف الكروت. بيتحفظوا على جهازك بس ومش بيتبعتوا لأي مكان تاني.</div>' +
      '</div>';
    h += '<div style="text-align:center"><button class="link" data-act="offline">متابعة بدون راوتر (توليد وتصدير كروت)</button></div>';
    return h;
  }

  function connResult(r) {
    if (!r) return '';
    if (r.ok) {
      var method = r.method === 'rest' ? 'REST API' : 'API كلاسيكي';
      var v = String(r.version || '').replace(/\s*\(.*\)\s*/, '');
      return '<div class="status ok" style="margin-top:12px"><span class="dot"></span><span>تم الاتصال</span>' +
        (v ? '<span class="st-m">' + esc(v) + '</span>' : '') +
        (r.board ? '<span class="st-m">' + esc(r.board) + '</span>' : '') +
        '<span class="st-b">' + method + '</span></div>';
    }
    return '<div class="status err" style="margin-top:12px;display:block"><div style="display:flex;gap:10px;align-items:flex-start">' +
      '<span class="dot" style="margin-top:7px"></span><div><div>' + esc(r.error || 'فشل الاتصال') + '</div>' +
      (r.hint ? '<div class="hint" style="margin-top:6px">' + esc(r.hint) + '</div>' : '') + '</div></div></div>';
  }

  function connLine() {
    if (!S.conn) return '<div class="status info"><span class="dot"></span><span>بدون راوتر — الكروت هتتصدّر كملف استيراد</span></div>';
    var m = S.conn.method === 'rest' ? 'REST' : 'API';
    var v = String(S.conn.version || '').replace(/\s*\(.*\)\s*/, '');
    return '<div class="status ok"><span class="dot"></span><span>متصل</span>' +
      '<span class="st-m">' + esc(S.settings.host) + '</span>' +
      (v ? '<span class="st-m">' + esc(v) + '</span>' : '') +
      '<span class="st-b">' + m + '</span></div>';
  }

  function cardsScreen() {
    var o = S.opts, b = S.batch;
    var h = appbar('كروت الواي فاي', S.conn ? 'متصل بالراوتر' : 'وضع بدون راوتر');
    h += '<div class="card tight">' + connLine() +
      '<div class="rowline" style="margin-top:12px"><div class="h" style="margin:0">عدد الكروت</div>' +
      '<div class="stepper"><button data-act="cnt" data-d="-1">−</button><div class="val">' + o.count + '</div>' +
      '<button data-act="cnt" data-d="1">+</button></div></div></div>';

    h += '<div class="card tight"><div class="h">المدة</div><div class="chips">' +
      DURATIONS.map(function (d) {
        return '<button class="chip' + (o.duration === d.v ? ' active' : '') + '" data-act="dur" data-v="' + d.v + '">' + d.l + '</button>';
      }).join('') + '</div></div>';

    h += '<div class="card tight">' +
      '<button class="adv-toggle' + (S.adv ? ' open' : '') + '" data-act="adv">خيارات متقدمة <span class="ar">▾</span></button>' +
      '<div class="' + (S.adv ? '' : 'hidden') + '">' +
      '<label class="fl">اسم الشبكة (SSID) اللي هيظهر على الكارت</label>' +
      '<input id="ssid" type="text" autocomplete="off" placeholder="مثال: Moamen-WiFi" value="' + esc(o.ssid) + '">' +
      '<div class="grid2" style="margin-top:10px">' +
      '<div><label class="fl">طول اسم المستخدم</label><input id="ulen" class="ltr" type="number" inputmode="numeric" value="' + o.userLen + '"></div>' +
      '<div><label class="fl">طول كلمة المرور</label><input id="plen" class="ltr" type="number" inputmode="numeric" value="' + o.passLen + '"></div>' +
      '</div>' +
      '<label class="fl">بادئة اسم المستخدم (اختياري)</label>' +
      '<input id="prefix" class="ltr" type="text" autocomplete="off" placeholder="مثال: G-" value="' + esc(o.prefix) + '">' +
      '<label class="fl">البروفايل على الراوتر</label>' + profileSelect() +
      '<label class="fl">حد البيانات</label><div class="chips">' +
      LIMITS.map(function (x) {
        return '<button class="chip' + (o.bytes === x.v ? ' active' : '') + '" data-act="bytes" data-v="' + x.v + '">' + x.l + '</button>';
      }).join('') + '</div>' +
      '<label class="fl">اسم الدفعة (بيظهر في السجل وعلى الكارت)</label>' +
      '<input id="label" type="text" autocomplete="off" placeholder="مثال: كروت ديسمبر" value="' + esc(o.label) + '">' +
      '<label class="fl">ملاحظة تتكتب على الراوتر (كومنت)</label>' +
      '<input id="comment" type="text" autocomplete="off" value="' + esc(o.comment) + '">' +
      '<label class="fl">عنوان الكارت</label>' +
      '<input id="ctitle" type="text" autocomplete="off" value="' + esc(o.title) + '">' +
      '<label class="fl">عدد الكروت في الصفحة</label><div class="chips">' +
      PERPAGE.map(function (n) {
        return '<button class="chip' + (o.perPage === n ? ' active' : '') + '" data-act="pp" data-v="' + n + '">' + n + '</button>';
      }).join('') + '</div>' +
      '</div></div>';

    h += '<div class="card tight"><div class="rowline"><div class="h" style="margin:0">الكروت<span class="pill">' + b.cards.length + '</span></div>' +
      '<button class="link" data-act="regen">توليد جديد</button></div>' +
      '<div class="vlist" style="margin-top:10px">' + b.cards.map(function (c, i) {
        var badge = c.ok === true ? '<span class="badge ok">تم</span>'
          : c.ok === false ? '<span class="badge err">فشل</span>' : '<span class="badge new">جاهز</span>';
        return '<div class="vrow"><div class="idx">' + (i + 1) + '</div><div class="cred">' +
          '<div class="u">' + esc(c.u) + '</div><div class="p">' + esc(c.p) + '</div>' +
          (c.error ? '<div class="hint" style="color:#ffb4b4">' + esc(c.error) + '</div>' : '') +
          '</div>' + badge + '</div>';
      }).join('') + '</div></div>';

    h += '<div class="card tight"><div class="h">تصدير</div>' +
      '<div class="btn-row" style="margin-top:0">' +
      '<button class="btn soft small" data-act="export-rsc">ملف استيراد (.rsc)</button>' +
      '<button class="btn soft small" data-act="export-csv">CSV</button></div>' +
      '<div class="hint">ملف .rsc ترفعه على الراوتر من Files ← Import، وملف CSV يفتح في إكسل.</div></div>';

    var label = S.conn ? ('إنشاء ' + b.cards.filter(function (c) { return c.ok !== true; }).length + ' كارت على الراوتر')
      : 'تصدير ملف الاستيراد';
    h += '<div class="bottombar"><div class="inner">' +
      '<button class="btn primary" data-act="create">' + label + '</button>' +
      '<div class="btn-row">' +
      '<button class="btn ghost small" data-act="sheet">طباعة / PDF</button>' +
      '<button class="btn ghost small" data-act="history">السجل</button>' +
      '</div></div></div>';
    return h;
  }

  function profileSelect() {
    var list = [];
    if (S.conn && S.conn.profiles && S.conn.profiles.length) list = S.conn.profiles.slice();
    if (list.indexOf(S.opts.profile) < 0) list.unshift(S.opts.profile);
    return '<select id="profile">' + list.map(function (p) {
      return '<option value="' + esc(p) + '"' + (p === S.opts.profile ? ' selected' : '') + '>' + esc(p) + '</option>';
    }).join('') + '</select>';
  }

  function historyScreen() {
    var h = appbar('السجل', 'الدفعات اللي عملتها');
    h += '<div class="card tight">';
    if (!S.history.length) {
      h += '<div class="empty">مفيش دفعات لسه.</div>';
    } else {
      h += S.history.map(function (b) {
        return '<div class="batchrow"><div class="b1"><div class="t">' + esc(b.label || 'دفعة') + '</div>' +
          '<div class="d">' + dateStr(b.createdAt) + ' · ' + b.made + '/' + b.total + ' كارت · ' + esc(b.uptimeLabel || '') + '</div></div>' +
          '<button class="icon-btn" data-act="open-batch" data-id="' + esc(b.id) + '">↗</button>' +
          '<button class="icon-btn" data-act="del-batch" data-id="' + esc(b.id) + '">✕</button></div>';
      }).join('');
    }
    h += '</div>';
    h += '<button class="btn ghost" data-act="back">رجوع</button>';
    return h;
  }

  function sheetModal() {
    var o = S.opts;
    return '<div class="overlay" style="background:rgba(6,10,14,.82)"><div class="ov-box" style="max-width:420px;text-align:right">' +
      '<div class="h" style="font-size:16px">طباعة الكروت</div>' +
      '<div class="sheet-opt"><div class="k">اسم الشبكة</div></div>' +
      '<input id="mssid" type="text" autocomplete="off" value="' + esc(o.ssid || S.settings.ssid) + '" placeholder="Moamen-WiFi">' +
      '<div class="sheet-opt" style="margin-top:8px"><div class="k">عنوان الكارت</div></div>' +
      '<input id="mtitle" type="text" autocomplete="off" value="' + esc(o.title) + '">' +
      '<div class="sheet-opt" style="margin-top:8px"><div class="k">كروت في الصفحة</div></div>' +
      '<div class="chips">' + PERPAGE.map(function (n) {
        return '<button class="chip' + (o.perPage === n ? ' active' : '') + '" data-act="pp" data-v="' + n + '">' + n + '</button>';
      }).join('') + '</div>' +
      '<div style="height:14px"></div>' +
      '<button class="btn primary" data-act="do-print">طباعة</button>' +
      '<div class="btn-row"><button class="btn soft small" data-act="do-pdf">حفظ PDF ومشاركة</button></div>' +
      '<button class="link" data-act="close-sheet" style="width:100%">إلغاء</button>' +
      '</div></div>';
  }

  function render() {
    var html = S.screen === 'cards' ? cardsScreen() : S.screen === 'history' ? historyScreen() : connectScreen();
    if (S.sheet) html += sheetModal();
    $('root').innerHTML = html;
  }

  // ------------------------------------------------------------------ actions
  async function doConnect() {
    var host = (val('ip') || '').trim();
    if (!host) { toast('اكتب IP الراوتر الأول', true); return; }
    var cfg = {
      host: host,
      user: (val('usr') || 'admin').trim() || 'admin',
      pass: val('pwd'),
      mode: S.settings.mode,
      scheme: S.settings.scheme,
      restPort: parseInt(val('rport'), 10) || (S.settings.scheme === 'https' ? 443 : 80),
      apiPort: parseInt(val('aport'), 10) || 8728
    };
    overlay('بنحاول نتصل بالراوتر', host);
    var r = await ncall('router.test', cfg);
    hideOverlay();
    if (r.ok) {
      S.conn = r; S.cfg = cfg;
      S.settings = Object.assign(S.settings, cfg, { connected: true });
      if (r.profiles && r.profiles.length) {
        S.opts.profile = r.profiles.indexOf('default') >= 0 ? 'default' : r.profiles[0];
      }
      autoBatch();
      S.screen = 'cards';
      render();
      toast('تم الاتصال · ' + (r.version || '') + ' · جاهز ' + S.opts.count + ' كارت');
    } else {
      var box = $('connres');
      if (box) box.innerHTML = connResult(r);
      S.conn = null;
      toast(r.error || 'فشل الاتصال', true);
    }
  }

  async function doCreate() {
    if (!S.batch) return;
    if (!S.conn) { return doExport('rsc'); }
    var todo = S.batch.cards.filter(function (c) { return c.ok !== true; });
    if (!todo.length) { toast('كل الكروت متسجلة خلاص'); return; }
    overlay('بنضيف الكروت على الراوتر', '0 / ' + todo.length);
    setProgress(0, todo.length, '');
    var r = await ncall('router.create', {
      cfg: S.cfg, cards: todo, profile: S.batch.profile, uptime: S.batch.uptime,
      bytes: S.batch.bytes, comment: cardComment(), charset: CHARSET
    });
    hideOverlay();
    var results = r.results || [];
    var ok = 0, bad = 0;
    results.forEach(function (res, i) {
      var c = todo[i];
      if (!c) return;
      if (res.u && res.u !== c.u) c.u = res.u;
      c.ok = !!res.ok;
      c.error = res.error || '';
      if (res.ok) ok++; else bad++;
    });
    if (!results.length && !r.ok) {
      toast(r.error || 'فشل الإنشاء', true);
    } else {
      toast('تم إنشاء ' + ok + (bad ? ' · فشل ' + bad : ''), bad > 0);
    }
    await saveBatch();
    render();
  }

  async function doExport(kind) {
    if (!S.batch) return;
    await saveBatch();
    var r = await ncall(kind === 'csv' ? 'export.csv' : 'export.rsc', { id: S.batch.id });
    if (!r.ok) toast(r.error || 'فشل التصدير', true);
    else toast('الملف جاهز: ' + r.file);
  }

  async function doPrint() {
    var mssid = $('mssid'), mtitle = $('mtitle');
    if (mssid) S.opts.ssid = mssid.value;
    if (mtitle) S.opts.title = mtitle.value;
    if (S.batch) { S.batch.ssid = S.opts.ssid; }
    await saveBatch();
    var r = await ncall('sheet.print', {
      id: S.batch.id, perPage: S.opts.perPage, ssid: S.opts.ssid, title: S.opts.title
    });
    if (!r.ok) { toast(r.error || 'فشل فتح الطباعة', true); return; }
    S.sheet = false;
    render();
  }

  async function doPdf() {
    var mssid = $('mssid'), mtitle = $('mtitle');
    if (mssid) S.opts.ssid = mssid.value;
    if (mtitle) S.opts.title = mtitle.value;
    await saveBatch();
    overlay('بنعمل ملف PDF', 'ثواني...');
    var done = new Promise(function (res) { pending['pdf'] = res; });
    var r = await ncall('sheet.pdf', {
      id: S.batch.id, perPage: S.opts.perPage, ssid: S.opts.ssid, title: S.opts.title
    });
    if (!r.ok) { hideOverlay(); toast(r.error || 'فشل إنشاء PDF', true); return; }
    var res = await done;
    hideOverlay();
    S.sheet = false;
    render();
    if (res && res.ok) toast('ملف PDF جاهز للمشاركة');
    else toast((res && res.error) || 'فشل إنشاء PDF', true);
  }

  async function loadHistory() {
    var r = await ncall('history.list', {});
    S.history = r.batches || [];
    go('history');
  }

  async function openBatch(id) {
    var r = await ncall('history.get', { id: id });
    if (!r.ok || !r.batch) { toast('مش لاقي الدفعة', true); return; }
    S.batch = r.batch;
    S.opts.ssid = r.batch.ssid || S.opts.ssid;
    S.opts.profile = r.batch.profile || S.opts.profile;
    S.opts.duration = r.batch.uptime || S.opts.duration;
    S.opts.count = r.batch.cards ? r.batch.cards.length : S.opts.count;
    S.screen = 'cards';
    render();
  }

  function readAdvanced() {
    var o = S.opts;
    if ($('ssid')) o.ssid = val('ssid');
    if ($('ulen')) o.userLen = Math.min(12, Math.max(4, parseInt(val('ulen'), 10) || 6));
    if ($('plen')) o.passLen = Math.min(12, Math.max(4, parseInt(val('plen'), 10) || 6));
    if ($('prefix')) o.prefix = val('prefix').replace(/\s/g, '');
    if ($('profile')) o.profile = val('profile') || 'default';
    if ($('label')) o.label = val('label');
    if ($('comment')) o.comment = val('comment');
    if ($('ctitle')) o.title = val('ctitle');
    S.settings.ssid = o.ssid;
    S.settings.perPage = o.perPage;
    S.settings.title = o.title;
  }

  document.addEventListener('click', async function (e) {
    var el = e.target.closest('[data-act]');
    if (!el) return;
    var act = el.getAttribute('data-act');
    if (act === 'adv') { S.adv = !S.adv; readAdvanced(); render(); return; }
    if (act === 'mode') { S.settings.mode = el.getAttribute('data-v'); render(); return; }
    if (act === 'scheme') { S.settings.scheme = el.getAttribute('data-v'); render(); return; }
    if (act === 'connect') { readAdvanced(); await doConnect(); return; }
    if (act === 'offline') {
      S.conn = null; S.cfg = null;
      autoBatch(); S.screen = 'cards'; render(); return;
    }
    if (act === 'cnt') {
      readAdvanced();
      var d = parseInt(el.getAttribute('data-d'), 10);
      S.opts.count = Math.min(200, Math.max(1, S.opts.count + d));
      regen(); return;
    }
    if (act === 'dur') { readAdvanced(); S.opts.duration = el.getAttribute('data-v'); regen(); return; }
    if (act === 'bytes') { readAdvanced(); S.opts.bytes = el.getAttribute('data-v'); regen(); return; }
    if (act === 'pp') { readAdvanced(); S.opts.perPage = parseInt(el.getAttribute('data-v'), 10); render(); return; }
    if (act === 'regen') { readAdvanced(); regen(); return; }
    if (act === 'create') { readAdvanced(); await doCreate(); return; }
    if (act === 'export-rsc') { readAdvanced(); await doExport('rsc'); return; }
    if (act === 'export-csv') { readAdvanced(); await doExport('csv'); return; }
    if (act === 'sheet') { readAdvanced(); S.sheet = true; render(); return; }
    if (act === 'close-sheet') { S.sheet = false; render(); return; }
    if (act === 'do-print') { await doPrint(); return; }
    if (act === 'do-pdf') { await doPdf(); return; }
    if (act === 'history') { await loadHistory(); return; }
    if (act === 'back') { go(S.conn ? 'cards' : 'connect'); return; }
    if (act === 'open-batch') { await openBatch(el.getAttribute('data-id')); return; }
    if (act === 'del-batch') {
      await ncall('history.delete', { id: el.getAttribute('data-id') });
      await loadHistory(); return;
    }
  });

  window.appBack = function () {
    if (S.sheet) { S.sheet = false; render(); return; }
    if (S.screen !== 'connect') { S.screen = 'connect'; render(); return; }
    try { window.Native.call('app.exit', '{}'); } catch (e) { }
  };

  // -------------------------------------------------------------------- boot
  (async function boot() {
    try {
      var s = await ncall('settings.load', {});
      if (s && s.ok) S.settings = Object.assign(S.settings, s);
    } catch (e) { }
    S.opts.ssid = S.settings.ssid || '';
    S.opts.perPage = S.settings.perPage || 8;
    S.opts.title = S.settings.title || 'كروت الإنترنت';
    render();
  })();
})();
