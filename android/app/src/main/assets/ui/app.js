(function () {
  'use strict';

  var state = {
    phase: 'idle', error: '', hosts: [], activeId: '', connected: false, base: '',
    tunnelAlive: false, retryAttempt: 0, retryNextInMs: 0, autoConnect: true,
    notify: false, webError: '', version: '', rustVersion: '', webVisible: false
  };
  var retryDeadline = 0;
  var retryTotal = 1;
  var editorOpen = false;
  var diagOpen = false;
  var confirmOpen = false;
  var confirmAction = null;
  var editingId = '';
  var formHasPassword = false;
  var formHasKeyPass = false;
  var formAuth = 'password';
  var toastTimer = 0;

  function $(id) { return document.getElementById(id); }
  function esc(v) {
    return String(v == null ? '' : v).replace(/[&<>"']/g, function (c) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
    });
  }
  function hostLabel(h) {
    if (h.name) return h.name;
    if (h.user) return h.user + '@' + h.host;
    return h.host || '未命名电脑';
  }
  function activeHost() {
    if (!state.hosts) return null;
    for (var i = 0; i < state.hosts.length; i++) {
      if (state.hosts[i].id === state.activeId) return state.hosts[i];
    }
    return state.hosts.length ? state.hosts[0] : null;
  }
  function hasNative() { return !!(window.DshNative && typeof window.DshNative === 'object'); }
  function reportJsError(message) {
    try {
      if (window.DshNative && typeof window.DshNative.logClient === 'function') {
        window.DshNative.logClient('E', message);
      }
    } catch (_) { /* logging must never break the page */ }
  }
  window.addEventListener('error', function (ev) {
    var detail = 'H5 error: ' + (ev.message || 'unknown');
    if (ev.filename) detail += ' @' + ev.filename + ':' + (ev.lineno || 0) + ':' + (ev.colno || 0);
    if (ev.error && ev.error.stack) detail += ' ' + ev.error.stack;
    reportJsError(detail);
  });
  window.addEventListener('unhandledrejection', function (ev) {
    var r = ev && ev.reason;
    var text = r && (r.stack || r.message) ? (r.stack || r.message) : String(r);
    reportJsError('H5 unhandledrejection: ' + text);
  });
  function nativeJson(method) {
    if (!hasNative() || typeof window.DshNative[method] !== 'function') return null;
    var args = Array.prototype.slice.call(arguments, 1);
    try {
      var raw = window.DshNative[method].apply(window.DshNative, args);
      if (!raw) return null;
      return JSON.parse(raw);
    } catch (e) {
      reportJsError('nativeJson ' + method + ': ' + e);
      toast('本地接口错误：' + e);
      return null;
    }
  }
  function nativeVoid(method) {
    if (!hasNative() || typeof window.DshNative[method] !== 'function') return;
    var args = Array.prototype.slice.call(arguments, 1);
    try { window.DshNative[method].apply(window.DshNative, args); } catch (e) { toast('本地接口错误：' + e); }
  }
  function toast(message) {
    var el = $('toast');
    if (!el) return;
    el.textContent = message;
    el.hidden = false;
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { el.hidden = true; }, 2600);
  }

  function phaseTitle() {
    var h = activeHost();
    var label = h ? hostLabel(h) : '';
    switch (state.phase) {
      case 'connecting': return '正在连接' + (label ? ' · ' + label : '');
      case 'connected': return label ? '已连接到 ' + label : '已连接';
      case 'retrying': return '连接失败，正在自动重试';
      case 'failed': return '连接失败';
      default: return '连接到你的电脑';
    }
  }
  function phaseSubtitle() {
    var h = activeHost();
    var label = h ? hostLabel(h) : '';
    switch (state.phase) {
      case 'connecting': return '正在通过 SSH 建立安全隧道，并获取 dsh 访问令牌…';
      case 'connected': return 'SSH 隧道已就绪。打开 dsh 网页继续，或切换到另一台电脑。';
      case 'retrying': return '正在等待下一次自动重拨，隧道恢复后会自动重新打开工作台。';
      case 'failed': return state.error || '无法连接到电脑，请检查地址、账号与网络后重试。';
      default: return label ? '准备连接 ' + label + '。' : '添加一台电脑，通过 SSH 隧道连接你的 DeepSeek Harness。';
    }
  }
  function phaseLabel() {
    switch (state.phase) {
      case 'connecting': return '连接中';
      case 'connected': return '已连接';
      case 'retrying': return '重试中';
      case 'failed': return '失败';
      default: return '未连接';
    }
  }

  function renderHero() {
    var phase = state.phase || 'idle';
    var pill = $('phasePill');
    pill.className = 'pill ' + phase;
    pill.textContent = phaseLabel();
    var dot = $('heroDot');
    dot.className = 'status-dot ' + phase;
    $('heroTitle').textContent = phaseTitle();
    $('heroSub').textContent = phaseSubtitle();
    var err = $('heroError');
    if (state.error && phase !== 'failed' && phase !== 'retrying') {
      err.textContent = state.error; err.hidden = false;
    } else if (state.error && phase === 'retrying') {
      err.textContent = state.error; err.hidden = false;
    } else { err.hidden = true; }
    var retryBlock = $('retryBlock');
    if (phase === 'retrying') {
      retryBlock.hidden = false;
      tickRetry();
    } else { retryBlock.hidden = true; }
    var p = $('primaryBtn');
    var s = $('secondaryBtn');
    s.hidden = false;
    if (phase === 'connecting') {
      p.textContent = '取消连接'; p.onclick = function () { nativeVoid('cancel'); };
      s.hidden = true;
    } else if (phase === 'retrying') {
      p.textContent = '立即重试'; p.onclick = function () { nativeVoid('retry'); };
      s.textContent = '取消连接'; s.onclick = function () { nativeVoid('cancel'); };
    } else if (phase === 'connected') {
      p.textContent = '打开 dsh 网页'; p.onclick = function () { nativeVoid('openWeb'); };
      s.textContent = '断开连接'; s.onclick = function () { nativeVoid('disconnect'); };
    } else if (phase === 'failed') {
      p.textContent = '重新连接'; p.onclick = function () { nativeVoid('retry'); };
      s.textContent = '清除失败'; s.onclick = function () { nativeVoid('cancel'); };
    } else {
      p.textContent = activeHost() ? '连接电脑' : '添加电脑';
      p.onclick = function () {
        if (activeHost()) nativeVoid('connectActive'); else openEditor(null);
      };
      s.hidden = true;
    }
    p.disabled = !hasNative();
    var webErr = $('webErrorCard');
    if (state.webError) {
      $('webErrorText').textContent = state.webError;
      webErr.hidden = false;
    } else { webErr.hidden = true; }
  }

  function tickRetry() {
    if (state.phase !== 'retrying') return;
    var now = Date.now();
    var remain = Math.max(0, Math.ceil((retryDeadline - now) / 1000));
    var text = '第 ' + state.retryAttempt + ' 次重试';
    if (state.retryNextInMs > 0) {
      if (remain > 0) text += '，' + remain + ' 秒后重新拨号';
      else text += '，正在重新拨号…';
    } else { text += '，正在拨号…'; }
    if (state.error) text += ' · ' + state.error;
    $('retryText').textContent = text;
    var bar = $('retryBar');
    if (state.retryNextInMs > 0 && remain > 0) {
      var pct = Math.max(4, Math.min(100, Math.round(remain * 1000 / retryTotal * 100)));
      bar.style.width = pct + '%';
    } else { bar.style.width = '35%'; }
  }

  function renderHosts() {
    var list = $('hostList');
    var hosts = state.hosts || [];
    $('emptyHosts').hidden = hosts.length > 0;
    list.hidden = hosts.length === 0;
    var html = '';
    for (var i = 0; i < hosts.length; i++) {
      var h = hosts[i];
      var active = h.id === state.activeId;
      var tags = '';
      if (active) tags += '<span class="tag active">当前</span>';
      tags += '<span class="tag">' + (h.authType === 'key' ? '私钥' : '密码') + '</span>';
      if (h.health) tags += '<span class="tag ' + (h.health.indexOf('失败') >= 0 ? 'bad' : 'ok') + '">' + esc(h.health) + '</span>';
      html += '<div class="host-card' + (active ? ' active' : '') + '" data-id="' + esc(h.id) + '">' +
        '<div class="host-top"><div><h3 class="host-name">' + esc(hostLabel(h)) + '</h3>' +
        '<p class="host-meta">' + esc(h.user) + '@' + esc(h.host) + ':' + esc(h.port) +
        ' <span class="arrow">→</span> ' + esc(h.remoteHost || '127.0.0.1') + ':' + esc(h.remotePort || 3080) + '</p></div></div>' +
        '<div class="host-tags">' + tags + '</div>' +
        '<div class="host-actions">' +
        '<button class="btn primary" type="button" data-act="connect" data-id="' + esc(h.id) + '">' +
        (active && state.phase === 'connected' ? '重新连接' : '连接') + '</button>' +
        '<button class="btn ghost small" type="button" data-act="edit" data-id="' + esc(h.id) + '">编辑</button>' +
        '<button class="btn ghost small" type="button" data-act="probe" data-id="' + esc(h.id) + '">测试</button>' +
        '<button class="btn ghost small danger" type="button" data-act="delete" data-id="' + esc(h.id) + '">删除</button>' +
        '</div></div>';
    }
    list.innerHTML = html;
  }

  function renderSettings() {
    var ac = $('autoConnectSwitch');
    if (ac.checked !== !!state.autoConnect) ac.checked = !!state.autoConnect;
    var nt = $('notifySwitch');
    if (nt.checked !== !!state.notify) nt.checked = !!state.notify;
    var v = state.version || '?';
    var rv = state.rustVersion || '?';
    $('versionText').textContent = 'App v' + v + ' · Rust ' + rv + (state.base ? ' · 隧道 ' + state.base : '');
  }

  function render() {
    document.body.classList.toggle('web-visible', !!state.webVisible);
    renderHero();
    renderHosts();
    renderSettings();
  }

  function callNative(method) {
    var args = Array.prototype.slice.call(arguments, 1);
    if (!hasNative() || typeof window.DshNative[method] !== 'function') return null;
    try { return window.DshNative[method].apply(window.DshNative, args); } catch (e) { return null; }
  }

  // ── host editor ─────────────────────────────────────────────────────────
  function setAuthUi() {
    var btns = document.querySelectorAll('#authSeg .seg-btn');
    for (var i = 0; i < btns.length; i++) {
      btns[i].classList.toggle('active', btns[i].getAttribute('data-auth') === formAuth);
    }
    $('passwordFields').hidden = formAuth !== 'password';
    $('keyFields').hidden = formAuth !== 'key';
  }
  function updateSecretHints() {
    var ph = $('fPassword');
    ph.placeholder = formHasPassword ? '已保存密码；留空不修改' : '登录密码';
    $('passwordHint').hidden = !formHasPassword;
    var kp = $('fKeyPass');
    kp.placeholder = formHasKeyPass ? '已保存口令；留空不修改' : '没有口令可留空';
    $('keyPassHint').hidden = !formHasKeyPass;
  }
  function updateKeyUi() {
    var name = $('keyName');
    var baseName = window.__formKeyName || '';
    name.textContent = baseName || '未选择私钥文件';
  }
  function openEditor(host) {
    editingId = host ? host.id : '';
    formHasPassword = !!(host && host.hasPassword);
    formHasKeyPass = !!(host && host.hasKeyPass);
    formAuth = (host && host.authType === 'key') ? 'key' : 'password';
    $('editorTitle').textContent = host ? '编辑电脑' : '添加电脑';
    $('editorError').hidden = true;
    $('fName').value = host ? (host.name || '') : '';
    $('fHost').value = host ? (host.host || '') : '';
    $('fPort').value = host ? String(host.port || 22) : '22';
    $('fUser').value = host ? (host.user || '') : '';
    $('fRemoteHost').value = host ? (host.remoteHost || '127.0.0.1') : '127.0.0.1';
    $('fRemotePort').value = host ? String(host.remotePort || 3080) : '3080';
    $('fPassword').value = '';
    $('fKeyPass').value = '';
    $('fKeyPath').value = host ? (host.keyPath || '') : '';
    window.__formKeyName = host ? (host.keyName || (host.keyPath || '').split('/').pop() || '') : '';
    updateKeyUi();
    setAuthUi();
    updateSecretHints();
    $('editorModal').hidden = false;
    editorOpen = true;
  }
  function closeEditor() { $('editorModal').hidden = true; editorOpen = false; }
  function editorError(msg) {
    var el = $('editorError'); el.textContent = msg; el.hidden = false;
  }
  function saveEditor() {
    if (formAuth === 'key' && !$('fKeyPath').value.trim()) { editorError('请选择私钥文件'); return; }
    var payload = {
      id: editingId,
      name: $('fName').value,
      host: $('fHost').value,
      port: $('fPort').value,
      user: $('fUser').value,
      remoteHost: $('fRemoteHost').value,
      remotePort: $('fRemotePort').value,
      authType: formAuth,
      password: $('fPassword').value,
      keyPath: $('fKeyPath').value,
      keyPass: $('fKeyPass').value
    };
    var result = null;
    if (hasNative()) {
      try { result = JSON.parse(window.DshNative.saveHost(JSON.stringify(payload))); } catch (e) { result = { ok: false, error: '本地接口错误：' + e }; }
    }
    if (!result) { editorError('本地接口不可用'); return; }
    if (!result.ok) { editorError(result.error || '保存失败'); return; }
    closeEditor();
    toast('已保存电脑');
    // state push will refresh the list; also pull immediately
    nativeVoid('refresh');
  }

  // ── modal helpers ───────────────────────────────────────────────────────
  function showConfirm(title, body, okText, action) {
    $('confirmTitle').textContent = title;
    $('confirmBody').textContent = body;
    $('confirmOk').textContent = okText;
    confirmAction = action;
    $('confirmModal').hidden = false;
    confirmOpen = true;
  }
  function closeConfirm() { $('confirmModal').hidden = true; confirmOpen = false; confirmAction = null; }

  function openDiag(checkResult) {
    var text = '';
    try { text = hasNative() ? window.DshNative.diagnostics() : ''; } catch (e) { text = '读取诊断失败：' + e; }
    var header = checkResult ? checkResult + '\n\n' : '';
    $('diagText').textContent = header + (text || '（无诊断信息）');
    $('diagText').scrollTop = 0;
    $('diagCopyBtn').disabled = !text;
    $('diagModal').hidden = false;
    diagOpen = true;
  }
  function closeDiag() { $('diagModal').hidden = true; diagOpen = false; }

  function bind() {
    $('addHostBtn').addEventListener('click', function () { openEditor(null); });
    $('primaryBtn').addEventListener('click', function () { if (typeof $('primaryBtn').onclick === 'function') $('primaryBtn').onclick(); });
    $('secondaryBtn').addEventListener('click', function () { if (typeof $('secondaryBtn').onclick === 'function') $('secondaryBtn').onclick(); });
    $('retryWebBtn').addEventListener('click', function () { nativeVoid('openWeb'); });

    $('hostList').addEventListener('click', function (ev) {
      var btn = ev.target.closest ? ev.target.closest('button[data-act]') : null;
      if (!btn) return;
      var id = btn.getAttribute('data-id');
      var act = btn.getAttribute('data-act');
      var host = null;
      for (var i = 0; i < (state.hosts || []).length; i++) if (state.hosts[i].id === id) host = state.hosts[i];
      if (act === 'connect') { nativeVoid('connectHost', id); }
      else if (act === 'edit' && host) { openEditor(host); }
      else if (act === 'probe') { toast('正在测试连接…'); nativeVoid('probeHost', id); }
      else if (act === 'delete' && host) {
        showConfirm('删除电脑', '确定删除「' + hostLabel(host) + '」吗？已保存的登录凭据也会一起删除。', '删除', function () {
          nativeVoid('deleteHost', id);
          toast('已删除');
        });
      }
    });

    $('autoConnectSwitch').addEventListener('change', function () { nativeVoid('setAutoConnect', this.checked); });
    $('notifySwitch').addEventListener('change', function () { nativeVoid('setNotify', this.checked); });

    $('diagBtn').addEventListener('click', function () { openDiag(); });
    $('diagCheckBtn').addEventListener('click', function () {
      var result = nativeJson('checkTunnel');
      if (!result || !(result.started || result.busy)) { toast('当前没有可检测的隧道'); return; }
      this.disabled = true;
      this.textContent = '检测中…';
    });
    $('diagCopyBtn').addEventListener('click', function () {
      var ok = nativeJson('copyText', 'DSH 诊断信息', $('diagText').textContent);
      toast(ok && ok.ok ? '已复制诊断信息' : '复制失败');
    });
    $('resetHostsBtn').addEventListener('click', function () {
      showConfirm('重置信任的电脑', '会删除本机保存的 SSH 主机指纹（known_hosts）。下次连接时将会重新确认电脑身份，不会删除已保存的电脑和凭据。', '重置', function () {
        nativeVoid('resetKnownHosts');
      });
    });

    $('editorSaveBtn').addEventListener('click', saveEditor);
    $('editorCancelBtn').addEventListener('click', closeEditor);
    $('editorCancelBtn').addEventListener('click', function () { closeEditor(); });
    $('pickKeyBtn').addEventListener('click', function () {
      nativeVoid('pickKey');
    });
    var segBtns = document.querySelectorAll('#authSeg .seg-btn');
    for (var i = 0; i < segBtns.length; i++) {
      segBtns[i].addEventListener('click', function () {
        formAuth = this.getAttribute('data-auth') || 'password';
        setAuthUi();
      });
    }
    var closers = document.querySelectorAll('[data-close]');
    for (var j = 0; j < closers.length; j++) {
      closers[j].addEventListener('click', function () {
        var id = this.getAttribute('data-close');
        if (id === 'editor') closeEditor();
        else if (id === 'diag') closeDiag();
        else if (id === 'confirm') closeConfirm();
      });
    }
    $('confirmCancel').addEventListener('click', closeConfirm);
    $('confirmOk').addEventListener('click', function () {
      var act = confirmAction;
      closeConfirm();
      if (typeof act === 'function') act();
    });
    window.addEventListener('resize', function () { render(); });
    setInterval(tickRetry, 500);
    if (hasNative()) nativeVoid('ready');
    nativeVoid('refresh');
  }

  window.DshUi = {
    setNativeAvailable: function (ok) { /* bridge ready */ },
    onState: function (s) {
      if (!s || typeof s !== 'object') return;
      state = s;
      if (state.phase === 'retrying' && state.retryNextInMs > 0) {
        retryDeadline = Date.now() + state.retryNextInMs;
        retryTotal = Math.max(1, state.retryNextInMs);
      } else { retryDeadline = 0; retryTotal = 1; }
      render();
    },
    toast: function (msg) { toast(msg || ''); },
    onTunnelCheck: function (result) {
      $('diagCheckBtn').disabled = false;
      $('diagCheckBtn').textContent = '检测隧道';
      if (!diagOpen) return;
      openDiag(result);
    },
    onProbe: function (id, ok, ms) {
      var h = null;
      for (var i = 0; i < (state.hosts || []).length; i++) if (state.hosts[i].id === id) h = state.hosts[i];
      var label = h ? hostLabel(h) : '电脑';
      toast(ok ? '连接测试成功：' + label + '（' + ms + 'ms）' : '无法连接：' + label);
    },
    onKeyPicked: function (ok, path, name, err) {
      if (!ok) { toast(err || '未选择私钥文件'); return; }
      $('fKeyPath').value = path || '';
      window.__formKeyName = name || (path || '').split('/').pop() || '';
      updateKeyUi();
      toast('已选择私钥文件');
    },
    handleBack: function () {
      if (editorOpen) { closeEditor(); return true; }
      if (diagOpen) { closeDiag(); return true; }
      if (confirmOpen) { closeConfirm(); return true; }
      return false;
    }
  };

  // notification toggle requires Android permission; the native result pushes a fresh state.
  window.addEventListener('DOMContentLoaded', function () {
    bind();
  });
})();
