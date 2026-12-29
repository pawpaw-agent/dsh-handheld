(function () {
  'use strict';

  var state = {
    phase: 'idle', error: '', hosts: [], activeId: '', connected: false, base: '',
    tunnelAlive: false, retryAttempt: 0, retryNextInMs: 0, autoConnect: true,
    notify: false, webError: '', version: '', rustVersion: '', webVisible: false,
    storageError: ''
  };
  var retryDeadline = 0;
  var retryTotal = 1;
  var editorOpen = false;
  var diagOpen = false;
  var confirmOpen = false;
  var confirmAction = null;
  var editingId = '';
  var formAuth = 'password';
  var toastTimer = 0;
  var pickKeyPending = false;
  var actionLocks = {};
  var lastStateKey = null;
  var lastHostsKey = null;
  var lastHeroKey = null;
  var lastSettingsKey = null;
  var lastStorageText = null;
  var lastBodyWebVisible = null;
  var lastRetryText = null;
  var lastRetryWidth = null;
  var DUP_GUARD_MS = 350;

  function $(id) { return document.getElementById(id); }
  function esc(v) {
    return String(v == null ? '' : v).replace(/[&<>"']/g, function (c) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
    });
  }
  function setHidden(el, hidden) {
    if (el && el.hidden !== !!hidden) el.hidden = !!hidden;
  }
  function setText(el, text) {
    if (el && el.textContent !== text) el.textContent = text;
  }
  function hostLabel(h) {
    if (h.name) return h.name;
    if (h.user) return h.user + '@' + h.host;
    return h.host || '未命名电脑';
  }
  function findHost(id) {
    var hosts = state.hosts || [];
    for (var i = 0; i < hosts.length; i++) if (hosts[i].id === id) return hosts[i];
    return null;
  }
  function activeHost() {
    if (!state.hosts || !state.hosts.length) return null;
    for (var i = 0; i < state.hosts.length; i++) {
      if (state.hosts[i].id === state.activeId) return state.hosts[i];
    }
    return state.hosts[0];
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
  // 同一次用户动作在极短时间内被重复触发时（双击、连点）只允许通过一次。
  function acquire(key, ms) {
    var now = performance.now();
    var until = actionLocks[key];
    if (until && now < until) return false;
    actionLocks[key] = now + (ms || DUP_GUARD_MS);
    return true;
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

  function renderStorage() {
    var raw = state.storageError == null ? '' : String(state.storageError).trim();
    var text = raw
      ? '安全存储异常：' + raw
      : '';
    if (text === lastStorageText) return;
    lastStorageText = text;
    var card = $('storageErrorCard');
    if (!card) return;
    if (text) {
      card.textContent = text;
      setHidden(card, false);
    } else {
      card.textContent = '';
      setHidden(card, true);
    }
  }

  function renderHero(hostsJson) {
    var sig = JSON.stringify([
      state.phase, state.error, state.webError, state.activeId,
      state.retryAttempt, state.retryNextInMs, hasNative()
    ]) + '|' + hostsJson;
    if (sig === lastHeroKey) return;
    lastHeroKey = sig;

    var phase = state.phase || 'idle';
    var pill = $('phasePill');
    var pillClass = 'pill ' + phase;
    if (pill.className !== pillClass) pill.className = pillClass;
    setText(pill, phaseLabel());
    var dot = $('heroDot');
    var dotClass = 'status-dot ' + phase;
    if (dot.className !== dotClass) dot.className = dotClass;
    setText($('heroTitle'), phaseTitle());
    setText($('heroSub'), phaseSubtitle());

    var err = $('heroError');
    if (state.error && phase !== 'failed') {
      setText(err, state.error);
      setHidden(err, false);
    } else {
      setHidden(err, true);
    }
    var retryBlock = $('retryBlock');
    if (phase === 'retrying') {
      setHidden(retryBlock, false);
      tickRetry();
    } else {
      setHidden(retryBlock, true);
      lastRetryText = null;
      lastRetryWidth = null;
    }

    var p = $('primaryBtn');
    var s = $('secondaryBtn');
    var sVisible = phase === 'retrying' || phase === 'connected' || phase === 'failed';
    setHidden(s, !sVisible);
    if (phase === 'connecting') {
      setText(p, '取消连接');
    } else if (phase === 'retrying') {
      setText(p, '立即重试');
      setText(s, '取消连接');
    } else if (phase === 'connected') {
      setText(p, '打开 dsh 网页');
      setText(s, '断开连接');
    } else if (phase === 'failed') {
      setText(p, '重新连接');
      setText(s, '清除失败');
    } else {
      setText(p, activeHost() ? '连接电脑' : '添加电脑');
    }
    p.disabled = !hasNative();

    var webErr = $('webErrorCard');
    if (state.webError) {
      setText($('webErrorText'), state.webError);
      setHidden(webErr, false);
    } else {
      setHidden(webErr, true);
    }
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
    if (text !== lastRetryText) {
      lastRetryText = text;
      setText($('retryText'), text);
    }
    var bar = $('retryBar');
    var width;
    if (state.retryNextInMs > 0 && remain > 0) {
      width = Math.max(4, Math.min(100, Math.round(remain * 1000 / retryTotal * 100))) + '%';
    } else { width = '35%'; }
    if (width !== lastRetryWidth) {
      lastRetryWidth = width;
      bar.style.width = width;
    }
  }

  function renderHosts(hostsJson) {
    var hosts = state.hosts || [];
    var sig = hostsJson + '|' + state.activeId + '|' + (state.phase === 'connected');
    if (sig === lastHostsKey) return;
    lastHostsKey = sig;

    var list = $('hostList');
    setHidden($('emptyHosts'), hosts.length > 0);
    setHidden(list, hosts.length === 0);
    var html = '';
    for (var i = 0; i < hosts.length; i++) {
      var h = hosts[i];
      var active = h.id === state.activeId;
      var health = typeof h.health === 'string' ? h.health : '';
      var tags = '';
      if (active) tags += '<span class="tag active">当前</span>';
      tags += '<span class="tag">' + (h.authType === 'key' ? '私钥' : '密码') + '</span>';
      if (health) tags += '<span class="tag ' + (health.indexOf('失败') >= 0 ? 'bad' : 'ok') + '">' + esc(health) + '</span>';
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
    var sig = JSON.stringify([
      state.autoConnect, state.notify, state.version, state.rustVersion, state.base
    ]);
    if (sig === lastSettingsKey) return;
    lastSettingsKey = sig;
    var ac = $('autoConnectSwitch');
    if (ac.checked !== !!state.autoConnect) ac.checked = !!state.autoConnect;
    var nt = $('notifySwitch');
    if (nt.checked !== !!state.notify) nt.checked = !!state.notify;
    var v = state.version || '?';
    var rv = state.rustVersion || '?';
    setText($('versionText'), 'App v' + v + ' · Rust ' + rv + (state.base ? ' · 隧道 ' + state.base : ''));
  }

  function render() {
    var hostsJson = '';
    try { hostsJson = JSON.stringify(state.hosts || []); } catch (_) { hostsJson = '[]'; }
    var webVisible = !!state.webVisible;
    if (lastBodyWebVisible !== webVisible) {
      lastBodyWebVisible = webVisible;
      document.body.classList.toggle('web-visible', webVisible);
    }
    renderStorage();
    renderHero(hostsJson);
    renderHosts(hostsJson);
    renderSettings();
  }

  function runPrimary() {
    // 原生状态可能在双击之间从“连接”切到“取消”，同一按钮不能立刻反向执行。
    if (!hasNative() || !acquire('primary')) return;
    var phase = state.phase || 'idle';
    if (phase === 'connecting') {
      if (acquire('cancel')) nativeVoid('cancel');
    } else if (phase === 'retrying' || phase === 'failed') {
      if (acquire('retry')) nativeVoid('retry');
    } else if (phase === 'connected') {
      openWebOnce();
    } else if (activeHost()) {
      if (acquire('connectActive')) nativeVoid('connectActive');
    } else {
      openEditor(null);
    }
  }
  function runSecondary() {
    if (!hasNative()) return;
    var phase = state.phase || 'idle';
    if (phase === 'connected') {
      if (acquire('disconnect')) nativeVoid('disconnect');
    } else if (phase === 'retrying' || phase === 'failed') {
      if (acquire('cancel')) nativeVoid('cancel');
    }
  }
  function openWebOnce() {
    if (!hasNative() || !acquire('openWeb')) return;
    nativeVoid('openWeb');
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
    var saved = findHost(editingId);
    var formHasPassword = saved && saved.hasPassword && saved.user === $('fUser').value.trim() &&
      saved.host.toLowerCase() === $('fHost').value.trim().toLowerCase() && saved.port === Number($('fPort').value || 22);
    var formHasKeyPass = saved && saved.hasKeyPass && saved.keyPath === $('fKeyPath').value;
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
    setText(name, baseName || '未选择私钥文件');
  }
  function setPickKeyBusy(busy) {
    pickKeyPending = !!busy;
    var btn = $('pickKeyBtn');
    if (!btn) return;
    btn.disabled = !!busy;
    setText(btn, busy ? '选择中…' : '选择文件');
  }
  function openEditor(host) {
    editingId = host ? host.id : '';
    formAuth = (host && host.authType === 'key') ? 'key' : 'password';
    actionLocks.saveHost = 0;
    setPickKeyBusy(false);
    $('editorTitle').textContent = host ? '编辑电脑' : '添加电脑';
    var err = $('editorError');
    err.textContent = '';
    err.hidden = true;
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
  function closeEditor() {
    if (!editorOpen) return;
    editorOpen = false;
    $('editorModal').hidden = true;
    // 密钥与口令只应存在于当前编辑会话内，关闭即清空；原生侧释放未保存的导入私钥。
    $('fPassword').value = '';
    $('fKeyPass').value = '';
    $('fKeyPath').value = '';
    window.__formKeyName = '';
    updateKeyUi();
    editingId = '';
    setPickKeyBusy(false);
    var err = $('editorError');
    err.textContent = '';
    err.hidden = true;
    nativeVoid('discardKey');
  }
  function editorError(msg) {
    var el = $('editorError'); el.textContent = msg; el.hidden = false;
  }
  function saveEditor() {
    if (!editorOpen) return;
    if (formAuth === 'key' && !$('fKeyPath').value.trim()) { editorError('请选择私钥文件'); return; }
    if (!hasNative() || typeof window.DshNative.saveHost !== 'function') { editorError('本地接口不可用'); return; }
    if (!acquire('saveHost', 400)) return;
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
    var result = nativeJson('saveHost', JSON.stringify(payload));
    if (!result) { editorError('保存失败'); return; }
    if (!result.ok) { editorError(result.error || '保存失败'); return; }
    // 原生保留已引用文件，仍按约定释放“未保存导入”的暂存私钥。
    closeEditor();
    toast('已保存电脑');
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
  function closeDiag() {
    if (!diagOpen) return;
    $('diagModal').hidden = true;
    diagOpen = false;
  }

  function bind() {
    ['fUser', 'fHost', 'fPort'].forEach(function (id) { $(id).addEventListener('input', updateSecretHints); });
    $('addHostBtn').addEventListener('click', function () { openEditor(null); });
    $('primaryBtn').addEventListener('click', runPrimary);
    $('secondaryBtn').addEventListener('click', runSecondary);
    $('retryWebBtn').addEventListener('click', openWebOnce);

    $('hostList').addEventListener('click', function (ev) {
      var target = ev.target;
      var btn = target && target.closest ? target.closest('button[data-act]') : null;
      if (!btn) return;
      var id = btn.getAttribute('data-id');
      var act = btn.getAttribute('data-act');
      var host = findHost(id);
      if (act === 'connect') {
        if (acquire('connect:' + id)) nativeVoid('connectHost', id);
      } else if (act === 'edit' && host) {
        openEditor(host);
      } else if (act === 'probe') {
        if (acquire('probe:' + id, 600)) { toast('正在测试连接…'); nativeVoid('probeHost', id); }
      } else if (act === 'delete' && host) {
        showConfirm('删除电脑', '确定删除「' + hostLabel(host) + '」吗？已保存的登录凭据也会一起删除。', '删除', function () {
          if (!acquire('delete:' + id, 400)) return;
          var result = nativeJson('deleteHost', id);
          if (result && result.ok === true) {
            toast('已删除');
          } else {
            var detail = result && result.error ? result.error : '本地存储写入失败';
            toast('删除失败：' + detail);
          }
        });
      }
    });

    $('autoConnectSwitch').addEventListener('change', function () { nativeVoid('setAutoConnect', this.checked); });
    $('notifySwitch').addEventListener('change', function () { nativeVoid('setNotify', this.checked); });

    $('diagBtn').addEventListener('click', function () { openDiag(); });
    $('diagCheckBtn').addEventListener('click', function () {
      var btn = this;
      if (btn.disabled) return;
      var result = nativeJson('checkTunnel');
      if (!result || !(result.started || result.busy)) { toast('当前没有可检测的隧道'); return; }
      if (result.busy) { toast('正在检测中…'); return; }
      btn.disabled = true;
      btn.textContent = '检测中…';
    });
    $('diagCopyBtn').addEventListener('click', function () {
      var ok = nativeJson('copyText', 'DSH 诊断信息', $('diagText').textContent);
      toast(ok && ok.ok ? '已复制诊断信息' : '复制失败');
    });
    $('resetHostsBtn').addEventListener('click', function () {
      showConfirm('重置信任的电脑', '会删除本机保存的 SSH 主机指纹（known_hosts）。下次连接时将会重新确认电脑身份，不会删除已保存的电脑和凭据。', '重置', function () {
        if (!acquire('resetKnownHosts', 600)) return;
        nativeVoid('resetKnownHosts');
      });
    });

    $('editorSaveBtn').addEventListener('click', saveEditor);
    $('editorCancelBtn').addEventListener('click', closeEditor);
    $('pickKeyBtn').addEventListener('click', function () {
      if (pickKeyPending) return;
      if (!hasNative() || typeof window.DshNative.pickKey !== 'function') { toast('本地接口不可用'); return; }
      setPickKeyBusy(true);
      try { window.DshNative.pickKey(); } catch (e) {
        setPickKeyBusy(false);
        reportJsError('pickKey: ' + e);
        toast('本地接口错误：' + e);
      }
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
    setInterval(tickRetry, 500);
    if (hasNative()) nativeVoid('ready');
    nativeVoid('refresh');
  }

  window.DshUi = {
    setNativeAvailable: function (ok) { /* bridge ready */ },
    onState: function (s) {
      if (!s || typeof s !== 'object') return;
      var prevPhase = state.phase;
      var prevRetryNext = state.retryNextInMs;
      var prevRetryAttempt = state.retryAttempt;
      state = s;
      if (state.phase === 'retrying' && state.retryNextInMs > 0) {
        var sameRetry = prevPhase === 'retrying' && prevRetryNext === state.retryNextInMs &&
          prevRetryAttempt === state.retryAttempt && retryDeadline > 0;
        if (!sameRetry) {
          retryDeadline = Date.now() + state.retryNextInMs;
          retryTotal = Math.max(1, state.retryNextInMs);
        }
      } else {
        retryDeadline = 0;
        retryTotal = 1;
      }
      var key = '';
      try { key = JSON.stringify(state); } catch (_) { key = ''; }
      if (key && key === lastStateKey) return;
      lastStateKey = key || null;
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
      var h = findHost(id);
      var label = h ? hostLabel(h) : '电脑';
      toast(ok ? '连接测试成功：' + label + '（' + ms + 'ms）' : '无法连接：' + label);
    },
    onKeyPicked: function (ok, path, name, err) {
      setPickKeyBusy(false);
      if (!editorOpen) {
        // 编辑器已关闭后到达的导入结果没有归属，立即释放原生暂存私钥。
        if (ok) nativeVoid('discardKey');
        return;
      }
      if (!ok) { toast(err || '未选择私钥文件'); return; }
      $('fKeyPath').value = path || '';
      $('fKeyPass').value = '';
      updateSecretHints();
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
