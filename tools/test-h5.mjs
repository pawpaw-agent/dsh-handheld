#!/usr/bin/env node
/**
 * 本地 H5 连接页（assets/ui）真实 DOM 回归。
 *
 * 用 Chrome 无头 + CDP 加载 assets/ui，注入 DshNative 桩记录桥调用，并收集页面 JS 异常。
 * 覆盖：每次点击一次桥调用、快速重复操作去重、保存/删除失败不假成功、编辑框密钥清理与
 * discardKey、storageError 中文提示、减少无效渲染。
 *
 * 用法：node tools/test-h5.mjs
 * 依赖：Node 22+（内置 WebSocket/fetch）+ Chrome/Chromium（可用 CHROME_BIN 指定路径）。
 */
import { spawn, spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import assert from "node:assert/strict";

const PAGE_URL = pathToFileURL(
  resolve(dirname(fileURLToPath(import.meta.url)), "../android/app/src/main/assets/ui/index.html")
).href;
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// 在 app.js 执行前注入；同步返回 JSON 字符串，与 Android @JavascriptInterface 一致。
const MOCK_SOURCE = `(function () {
  'use strict';
  var calls = [];
  var responses = {};
  var logs = [];
  window.__calls = calls;
  window.__clientLogs = logs;
  window.__pageErrors = [];
  window.__setResponse = function (name, value) {
    if (value === undefined) delete responses[name];
    else responses[name] = value;
  };
  window.__reset = function () {
    calls.length = 0;
    for (var k in responses) delete responses[k];
  };
  var defaults = {
    saveHost: '{"ok":true,"id":"h1"}',
    deleteHost: '{"ok":true}',
    resetKnownHosts: '{"ok":true}',
    copyText: '{"ok":true}',
    checkTunnel: '{"started":true}',
    diagnostics: '诊断信息'
  };
  window.DshNative = {};
  [
    'ready', 'getState', 'refresh', 'logClient', 'saveHost', 'deleteHost',
    'connectHost', 'connectActive', 'cancel', 'disconnect', 'retry', 'openWeb',
    'setAutoConnect', 'setNotify', 'pickKey', 'probeHost', 'resetKnownHosts',
    'diagnostics', 'checkTunnel', 'copyText', 'discardKey'
  ].forEach(function (name) {
    window.DshNative[name] = function () {
      var args = Array.prototype.slice.call(arguments);
      if (name === 'logClient') { logs.push(args); return '{}'; }
      calls.push([name].concat(args));
      var r = responses[name];
      if (typeof r === 'function') r = r.apply(null, args);
      if (r === undefined) r = defaults[name] || '{}';
      return typeof r === 'string' ? r : JSON.stringify(r);
    };
  });
  window.addEventListener('error', function (ev) {
    window.__pageErrors.push(String(ev.message || ev.error || 'error'));
  }, true);
  window.addEventListener('unhandledrejection', function (ev) {
    window.__pageErrors.push('unhandledrejection: ' + String(ev.reason));
  });
})();`;

function findChrome() {
  const candidates = [
    process.env.CHROME_BIN,
    "/usr/bin/google-chrome",
    "/usr/bin/google-chrome-stable",
    "/usr/bin/chromium",
    "/usr/bin/chromium-browser",
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
  ].filter(Boolean);
  for (const p of candidates) if (existsSync(p)) return p;
  for (const name of ["google-chrome", "google-chrome-stable", "chromium", "chromium-browser"]) {
    const r = spawnSync("which", [name], { encoding: "utf8" });
    if (r.status === 0 && r.stdout.trim()) return r.stdout.trim();
  }
  throw new Error("未找到 Chrome/Chromium，请用 CHROME_BIN 指定路径");
}

async function launchChrome() {
  const profile = mkdtempSync(join(tmpdir(), "dsh-h5-test-"));
  const child = spawn(findChrome(), [
    "--headless=new", "--no-sandbox", "--disable-gpu", "--disable-dev-shm-usage",
    "--remote-debugging-port=0", "--user-data-dir=" + profile, "about:blank"
  ], { stdio: ["ignore", "ignore", "pipe"], detached: process.platform !== "win32" });
  let stderr = "";
  child.stderr.on("data", (d) => { stderr += d; });
  const portFile = join(profile, "DevToolsActivePort");
  const until = Date.now() + 15000;
  while (Date.now() < until) {
    if (child.exitCode !== null) throw new Error("Chrome 提前退出：" + stderr.slice(-400));
    if (existsSync(portFile)) {
      const port = Number(readFileSync(portFile, "utf8").split(/\r?\n/)[0]);
      if (port > 0) {
        try {
          const list = await (await fetch("http://127.0.0.1:" + port + "/json/list")).json();
          const page = list.find((t) => t.type === "page" && t.webSocketDebuggerUrl);
          if (page) return { child, profile, page };
        } catch (_) { /* 端口先于 HTTP 就绪时重试 */ }
      }
    }
    await sleep(100);
  }
  try { process.kill(-child.pid, "SIGKILL"); } catch (_) {}
  throw new Error("等待 Chrome DevTools 超时：" + stderr.slice(-400));
}

function connectCdp(url) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url);
    let id = 0;
    const pending = new Map();
    ws.addEventListener("message", (ev) => {
      const msg = JSON.parse(ev.data);
      const p = msg.id && pending.get(msg.id);
      if (!p) return;
      pending.delete(msg.id);
      if (msg.error) p.reject(new Error(msg.error.message || JSON.stringify(msg.error)));
      else p.resolve(msg.result);
    });
    ws.addEventListener("open", () => resolve({
      send(method, params) {
        return new Promise((res, rej) => {
          const n = ++id;
          pending.set(n, { resolve: res, reject: rej });
          ws.send(JSON.stringify({ id: n, method, params: params || {} }));
        });
      },
      close() { try { ws.close(); } catch (_) {} }
    }));
    ws.addEventListener("error", () => reject(new Error("CDP WebSocket 连接失败")));
  });
}

async function cleanup(browser, cdp) {
  try { if (cdp) cdp.close(); } catch (_) {}
  if (browser) {
    try {
      if (process.platform === "win32") browser.child.kill("SIGKILL");
      else process.kill(-browser.child.pid, "SIGKILL");
    } catch (_) {
      try { browser.child.kill("SIGKILL"); } catch (_) {}
    }
    await sleep(50);
    try { rmSync(browser.profile, { recursive: true, force: true }); } catch (_) {}
  }
}

async function main() {
  let browser = null;
  let cdp = null;
  const stop = async (code) => {
    await cleanup(browser, cdp);
    process.exit(code);
  };
  process.once("SIGINT", () => stop(130));
  process.once("SIGTERM", () => stop(143));

  let passed = 0;
  const failures = [];
  try {
    browser = await launchChrome();
    cdp = await connectCdp(browser.page.webSocketDebuggerUrl);

    const evalPage = async (expression) => {
      const r = await cdp.send("Runtime.evaluate", { expression, returnByValue: true, awaitPromise: true });
      if (r.exceptionDetails) {
        const ex = r.exceptionDetails;
        throw new Error("页面脚本异常：" + (ex.exception?.description || ex.text || "unknown"));
      }
      return r.result.value;
    };
    const waitFor = async (fn, timeoutMs, label) => {
      const until = Date.now() + timeoutMs;
      let lastErr = null;
      while (Date.now() < until) {
        try { if (await fn()) return; } catch (e) { lastErr = e; }
        await sleep(30);
      }
      throw new Error("等待超时：" + label + (lastErr ? "（" + lastErr.message + "）" : ""));
    };
    const readyExpr = "document.readyState === 'complete' && !!window.DshUi && Array.isArray(window.__calls) && window.__calls.some(function (c) { return c[0] === 'refresh'; })";
    const waitReady = () => waitFor(async () => await evalPage(readyExpr), 10000, "H5 页面加载完成");
    const freshPage = async () => {
      // Do not let the previous document satisfy the ready check during navigation.
      await resetCalls();
      await cdp.send("Page.navigate", { url: PAGE_URL });
      await waitReady();
      await evalPage("window.__reset()");
    };
    const pushState = async (state) => await evalPage("window.DshUi.onState(" + JSON.stringify(state) + ")");
    const calls = async () => await evalPage("window.__calls.map(function (c) { return c.slice(); })");
    const resetCalls = async () => { await evalPage("window.__calls.length = 0"); };
    const setResponse = async (name, value) => await evalPage("window.__setResponse(" + JSON.stringify(name) + "," + JSON.stringify(value) + ")");
    const methods = (list) => list.map((c) => c[0]);
    const callsOf = (list, name) => list.filter((c) => c[0] === name);
    const click = async (selector) => {
      const ok = await evalPage("(function () { var el = document.querySelector(" + JSON.stringify(selector) + "); if (!el) return false; el.click(); return true; })()");
      if (!ok) throw new Error("找不到元素：" + selector);
    };
    const doubleClick = async (selector) => {
      const ok = await evalPage("(function () { var el = document.querySelector(" + JSON.stringify(selector) + "); if (!el) return false; el.click(); el.click(); return true; })()");
      if (!ok) throw new Error("找不到元素：" + selector);
    };
    const text = async (selector) => await evalPage("(function () { var el = document.querySelector(" + JSON.stringify(selector) + "); return el ? el.textContent : null; })()");
    const value = async (selector) => await evalPage("(function () { var el = document.querySelector(" + JSON.stringify(selector) + "); return el ? el.value : null; })()");
    const isHidden = async (selector) => await evalPage("(function () { var el = document.querySelector(" + JSON.stringify(selector) + "); return el ? el.hidden : null; })()");
    const setInputs = async (values) => {
      for (const [id, val] of Object.entries(values)) {
        const ok = await evalPage("(function () { var el = document.getElementById(" + JSON.stringify(id) + "); if (!el) return false; el.value = " + JSON.stringify(val) + "; return true; })()");
        if (!ok) throw new Error("找不到输入框：" + id);
      }
    };
    const assertNoPageErrors = async () => {
      const pageErrors = await evalPage("window.__pageErrors.slice()");
      const badLogs = (await evalPage("window.__clientLogs.slice()")).filter((l) => l[0] === "E");
      if (pageErrors.length || badLogs.length) {
        throw new Error("页面出现 JS 异常：" + JSON.stringify(pageErrors.concat(badLogs)));
      }
    };

    const hostA = {
      id: "h1", name: "书房电脑", host: "192.168.1.10", port: 22, user: "alice",
      remoteHost: "127.0.0.1", remotePort: 3080, authType: "password", keyPath: "",
      keyName: "", hasPassword: true, hasKeyPass: false, health: "", active: true
    };
    const baseState = (extra) => Object.assign({
      phase: "idle", error: "", hosts: [], activeId: "", connected: false, base: "",
      tunnelAlive: false, retryAttempt: 0, retryNextInMs: 0, autoConnect: true,
      notify: false, webError: "", version: "1.0", rustVersion: "0.1",
      webVisible: false, storageError: ""
    }, extra || {});
    const runTest = async (name, fn) => {
      try {
        await fn();
        await assertNoPageErrors();
        passed++;
      } catch (e) {
        failures.push(name);
        console.error("  ✗ " + name + "\n    " + String(e && e.stack ? e.stack : e).split("\n").slice(0, 4).join("\n    "));
      }
    };

    await cdp.send("Page.enable");
    await cdp.send("Runtime.enable");
    await cdp.send("Page.addScriptToEvaluateOnNewDocument", { source: MOCK_SOURCE });
    await cdp.send("Page.navigate", { url: PAGE_URL });
    await waitReady();
    const bootCalls = await calls();

    await runTest("初始化：ready 与 refresh 各一次，无 JS 异常", async () => {
      assert.deepEqual(bootCalls, [["ready"], ["refresh"]]);
    });

    await runTest("已连接主按钮：单击一次只调用一次 openWeb", async () => {
      await freshPage();
      await pushState(baseState({ phase: "connected", connected: true, base: "http://127.0.0.1:3080", hosts: [hostA], activeId: "h1" }));
      assert.equal(await text("#primaryBtn"), "打开 dsh 网页");
      await click("#primaryBtn");
      assert.deepEqual(await calls(), [["openWeb"]]);
    });

    await runTest("快速双击主/次按钮：每次操作只调用一次桥", async () => {
      await freshPage();
      await pushState(baseState({ phase: "connected", connected: true, base: "http://127.0.0.1:3080", hosts: [hostA], activeId: "h1" }));
      await doubleClick("#primaryBtn");
      await doubleClick("#secondaryBtn");
      assert.deepEqual(await calls(), [["openWeb"], ["disconnect"]]);
    });

    await runTest("连接中取消、空闲连接与无主机添加", async () => {
      for (const [phase, expected] of [["connecting", "cancel"], ["idle", "connectActive"]]) {
        await freshPage();
        await pushState(baseState({ phase, hosts: [hostA], activeId: "h1" }));
        assert.equal(await isHidden("#secondaryBtn"), true);
        await click("#primaryBtn");
        assert.deepEqual(await calls(), [[expected]]);
      }
      await freshPage();
      await pushState(baseState({ hosts: [], activeId: "" }));
      await click("#primaryBtn");
      assert.equal(await isHidden("#editorModal"), false);
      assert.equal(await text("#editorTitle"), "添加电脑");
    });

    await runTest("双击跨过状态切换时不反向取消连接", async () => {
      await freshPage();
      const state = baseState({ hosts: [hostA], activeId: "h1" });
      await pushState(state);
      await click("#primaryBtn");
      await pushState({ ...state, phase: "connecting" });
      assert.equal(await text("#primaryBtn"), "取消连接");
      await click("#primaryBtn");
      assert.deepEqual(await calls(), [["connectActive"]]);
    });

    await runTest("失败态重试与清除", async () => {
      await freshPage();
      await pushState(baseState({ phase: "failed", error: "连接超时", hosts: [hostA], activeId: "h1" }));
      await click("#primaryBtn");
      await click("#secondaryBtn");
      assert.deepEqual(await calls(), [["retry"], ["cancel"]]);
    });

    await runTest("重试态：立即重试/取消只调用一次并显示倒计时", async () => {
      await freshPage();
      await pushState(baseState({ phase: "retrying", error: "timeout", retryAttempt: 2, retryNextInMs: 5000, hosts: [hostA], activeId: "h1" }));
      assert.equal(await isHidden("#retryBlock"), false);
      assert.match(await text("#retryText"), /第 2 次重试.*秒后重新拨号/);
      await doubleClick("#primaryBtn");
      await doubleClick("#secondaryBtn");
      assert.deepEqual(await calls(), [["retry"], ["cancel"]]);
    });

    await runTest("主机卡片连接/测试/编辑：快速操作各只调用一次", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1", phase: "idle" }));
      await doubleClick('#hostList button[data-act="connect"]');
      await doubleClick('#hostList button[data-act="probe"]');
      assert.deepEqual(await calls(), [["connectHost", "h1"], ["probeHost", "h1"]]);
      assert.equal(await text("#toast"), "正在测试连接…");
      await evalPage("window.DshUi.onProbe('h1', true, 12)");
      assert.equal(await text("#toast"), "连接测试成功：书房电脑（12ms）");
      await click('#hostList button[data-act="edit"]');
      assert.equal(await isHidden("#editorModal"), false);
      assert.equal(await text("#editorTitle"), "编辑电脑");
      assert.equal(await value("#fHost"), "192.168.1.10");
      await resetCalls();
      await click("#editorCancelBtn");
      assert.deepEqual(await calls(), [["discardKey"]]);
    });

    await runTest("重试打开网页与设置开关：每次操作只调用一次桥", async () => {
      await freshPage();
      await pushState(baseState({ phase: "connected", connected: true, base: "http://127.0.0.1:3080", hosts: [hostA], activeId: "h1", webError: "页面加载失败" }));
      await resetCalls();
      await doubleClick("#retryWebBtn");
      assert.deepEqual(await calls(), [["openWeb"]]);
      await resetCalls();
      await click("#autoConnectSwitch");
      assert.deepEqual(await calls(), [["setAutoConnect", false]]);
      await resetCalls();
      await click("#notifySwitch");
      assert.deepEqual(await calls(), [["setNotify", true]]);
    });

    await runTest("诊断弹层：打开/检测/复制各调用一次桥", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1" }));
      await resetCalls();
      await click("#diagBtn");
      assert.equal(await isHidden("#diagModal"), false);
      assert.deepEqual(await calls(), [["diagnostics"]]);
      await resetCalls();
      await doubleClick("#diagCheckBtn");
      assert.deepEqual(await calls(), [["checkTunnel"]]);
      assert.equal(await evalPage("document.getElementById('diagCheckBtn').disabled"), true);
      assert.equal(await text("#diagCheckBtn"), "检测中…");
      await evalPage("window.DshUi.onTunnelCheck('隧道检测通过')");
      assert.equal(await evalPage("document.getElementById('diagCheckBtn').disabled"), false);
      assert.match(await text("#diagText"), /^隧道检测通过/);
      await resetCalls();
      await click("#diagCopyBtn");
      const copyCalls = await calls();
      assert.deepEqual(methods(copyCalls), ["copyText"]);
      assert.equal(copyCalls[0][1], "DSH 诊断信息");
      assert.match(copyCalls[0][2], /隧道检测通过/);
      assert.equal(await text("#toast"), "已复制诊断信息");
      await click("#diagModal .icon-btn");
      assert.equal(await isHidden("#diagModal"), true);
    });

    await runTest("重置信任电脑确认：快速连点只调用一次", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1" }));
      await click("#resetHostsBtn");
      assert.equal(await text("#confirmTitle"), "重置信任的电脑");
      await resetCalls();
      await doubleClick("#confirmOk");
      assert.deepEqual(await calls(), [["resetKnownHosts"]]);
    });

    await runTest("删除失败：不假成功，显示失败原因且保留主机", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1" }));
      await setResponse("deleteHost", { ok: false, error: "密钥库锁定" });
      await click('#hostList button[data-act="delete"]');
      assert.equal(await isHidden("#confirmModal"), false);
      assert.match(await text("#confirmBody"), /书房电脑/);
      await resetCalls();
      await doubleClick("#confirmOk");
      assert.deepEqual(await calls(), [["deleteHost", "h1"]]);
      assert.match(await text("#toast"), /删除失败.*密钥库锁定/);
      assert.equal(await isHidden("#toast"), false);
      assert.equal(await isHidden("#confirmModal"), true);
      assert.equal(await evalPage("document.querySelectorAll('#hostList .host-card').length"), 1);
    });

    await runTest("快速确认删除：同一台去重，不同电脑各提交一次", async () => {
      await freshPage();
      const hostB = { ...hostA, id: "h2", host: "192.168.1.11", active: false };
      await pushState(baseState({ hosts: [hostA, hostB], activeId: "h1" }));
      await resetCalls();
      await evalPage(`for (const id of ["h1", "h1", "h2"]) {
        document.querySelector('#hostList button[data-act="delete"][data-id="' + id + '"]').click();
        document.getElementById("confirmOk").click();
      }`);
      assert.deepEqual(await calls(), [["deleteHost", "h1"], ["deleteHost", "h2"]]);
    });

    await runTest("删除成功：仅成功后提示已删除，并更新空列表", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1" }));
      await setResponse("deleteHost", { ok: true });
      await click('#hostList button[data-act="delete"]');
      await resetCalls();
      await doubleClick("#confirmOk");
      assert.deepEqual(await calls(), [["deleteHost", "h1"]]);
      assert.equal(await text("#toast"), "已删除");
      await pushState(baseState({ hosts: [], activeId: "" }));
      assert.equal(await isHidden("#emptyHosts"), false);
      assert.equal(await evalPage("document.querySelectorAll('#hostList .host-card').length"), 0);
    });

    await runTest("更换端点或私钥后不再提示保留旧凭据", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1" }));
      await click('#hostList button[data-act="edit"]');
      assert.equal(await isHidden("#passwordHint"), false);
      await evalPage("fPort.value = '2200'; fPort.dispatchEvent(new Event('input'))");
      assert.equal(await isHidden("#passwordHint"), true);
      await click("#editorCancelBtn");
      const keyHost = { ...hostA, authType: "key", keyPath: "/old/key", hasKeyPass: true, hasPassword: false };
      await pushState(baseState({ hosts: [keyHost], activeId: "h1" }));
      await click('#hostList button[data-act="edit"]');
      assert.equal(await isHidden("#keyPassHint"), false);
      await evalPage("DshUi.onKeyPicked(true, '/new/key', 'new', '')");
      assert.equal(await isHidden("#keyPassHint"), true);
    });

    await runTest("保存失败：保留编辑框与输入，显示错误且不假成功", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [hostA], activeId: "h1" }));
      await click("#addHostBtn");
      await setInputs({ fName: "新电脑", fHost: "10.0.0.5", fPort: "22", fUser: "bob", fPassword: "secret-pw" });
      await setResponse("saveHost", { ok: false, error: "磁盘已满" });
      await resetCalls();
      await doubleClick("#editorSaveBtn");
      const cs = await calls();
      assert.deepEqual(methods(cs), ["saveHost"]);
      assert.equal(JSON.parse(cs[0][1]).password, "secret-pw");
      assert.equal(await isHidden("#editorModal"), false);
      assert.equal(await text("#editorError"), "磁盘已满");
      assert.equal(await isHidden("#editorError"), false);
      assert.equal(await value("#fPassword"), "secret-pw");
      assert.equal(await isHidden("#toast"), true);
    });

    await runTest("私钥方式未选文件：不调用桥并提示", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [] }));
      await click("#addHostBtn");
      await click('#authSeg .seg-btn[data-auth="key"]');
      await resetCalls();
      await click("#editorSaveBtn");
      assert.deepEqual(await calls(), []);
      assert.equal(await text("#editorError"), "请选择私钥文件");
      assert.equal(await isHidden("#editorModal"), false);
    });

    await runTest("保存成功：只调用一次 saveHost，释放暂存私钥并清空编辑框", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [] }));
      await click("#addHostBtn");
      await setInputs({ fName: "私钥电脑", fHost: "10.0.0.6", fPort: "22", fUser: "carol", fPassword: "hidden-pw" });
      await click('#authSeg .seg-btn[data-auth="key"]');
      await evalPage("window.DshUi.onKeyPicked(true, '/data/ssh_keys/key-123', 'key-123', '')");
      await setInputs({ fKeyPass: "key-pass" });
      assert.equal(await value("#fKeyPath"), "/data/ssh_keys/key-123");
      assert.equal(await text("#keyName"), "key-123");
      await setResponse("saveHost", { ok: true, id: "h9" });
      await resetCalls();
      await doubleClick("#editorSaveBtn");
      const cs = await calls();
      assert.equal(callsOf(cs, "saveHost").length, 1);
      assert.equal(callsOf(cs, "discardKey").length, 1);
      const payload = JSON.parse(callsOf(cs, "saveHost")[0][1]);
      assert.equal(payload.authType, "key");
      assert.equal(payload.keyPath, "/data/ssh_keys/key-123");
      assert.equal(payload.keyPass, "key-pass");
      assert.equal(await isHidden("#editorModal"), true);
      assert.equal(await value("#fPassword"), "");
      assert.equal(await value("#fKeyPass"), "");
      assert.equal(await value("#fKeyPath"), "");
      assert.equal(await isHidden("#editorError"), true);
      assert.equal(await text("#toast"), "已保存电脑");
    });

    await runTest("关闭编辑器：取消/多击/返回/遮罩各只释放一次并清空密钥", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [] }));
      await click("#addHostBtn");
      await setInputs({ fPassword: "pw1" });
      await click('#authSeg .seg-btn[data-auth="key"]');
      await evalPage("window.DshUi.onKeyPicked(true, '/data/ssh_keys/key-1', 'key-1', '')");
      await setInputs({ fKeyPass: "kp1" });
      await resetCalls();
      await doubleClick("#editorCancelBtn");
      assert.deepEqual(await calls(), [["discardKey"]]);
      assert.equal(await isHidden("#editorModal"), true);
      assert.equal(await value("#fPassword"), "");
      assert.equal(await value("#fKeyPass"), "");
      assert.equal(await value("#fKeyPath"), "");
      // 返回键
      await click("#addHostBtn");
      await setInputs({ fPassword: "pw2" });
      await resetCalls();
      assert.equal(await evalPage("window.DshUi.handleBack()"), true);
      assert.deepEqual(await calls(), [["discardKey"]]);
      assert.equal(await value("#fPassword"), "");
      // 遮罩
      await click("#addHostBtn");
      await setInputs({ fPassword: "pw3" });
      await resetCalls();
      await click("#editorModal .scrim");
      assert.deepEqual(await calls(), [["discardKey"]]);
      assert.equal(await value("#fPassword"), "");
      assert.equal(await isHidden("#editorModal"), true);
    });

    await runTest("选择私钥：防重复点击，关闭后迟到的导入结果立即释放", async () => {
      await freshPage();
      await pushState(baseState({ hosts: [] }));
      await click("#addHostBtn");
      await resetCalls();
      await doubleClick("#pickKeyBtn");
      assert.deepEqual(await calls(), [["pickKey"]]);
      assert.equal(await evalPage("document.getElementById('pickKeyBtn').disabled"), true);
      await evalPage("window.DshUi.onKeyPicked(true, '/data/ssh_keys/key-2', 'key-2', '')");
      assert.equal(await evalPage("document.getElementById('pickKeyBtn').disabled"), false);
      assert.equal(await value("#fKeyPath"), "/data/ssh_keys/key-2");
      assert.equal(await text("#keyName"), "key-2");
      // 关闭编辑器后，之前发起的导入结果迟到：不得写入新表单，且立即 discardKey。
      await click("#addHostBtn");
      await click("#pickKeyBtn");
      await click("#editorCancelBtn");
      await resetCalls();
      await evalPage("window.DshUi.onKeyPicked(true, '/data/ssh_keys/key-late', 'key-late', '')");
      assert.deepEqual(await calls(), [["discardKey"]]);
      assert.equal(await value("#fKeyPath"), "");
    });

    await runTest("storageError 非空显示中文提示，清空后隐藏", async () => {
      await freshPage();
      await pushState(baseState({ phase: "failed", error: "连接超时", storageError: "Keystore 不可用" }));
      assert.equal(await isHidden("#storageErrorCard"), false);
      const notice = await text("#storageErrorCard");
      assert.match(notice, /[\u4e00-\u9fa5]/);
      assert.match(notice, /Keystore 不可用/);
      assert.match(await text("#heroSub"), /连接超时/);
      await pushState(baseState({ phase: "failed", error: "连接超时", storageError: "" }));
      assert.equal(await isHidden("#storageErrorCard"), true);
      assert.equal(await text("#storageErrorCard"), "");
    });

    await runTest("减少无效渲染：相同 state 不重绘，局部变化只更新对应区域", async () => {
      await freshPage();
      const s1 = baseState({
        phase: "connected", connected: true, base: "http://127.0.0.1:3080",
        hosts: [hostA], activeId: "h1", version: "1.0", rustVersion: "0.1"
      });
      await pushState(s1);
      assert.equal(await evalPage("document.querySelectorAll('#hostList .host-card').length"), 1);
      assert.match(await text("#versionText"), /App v1\.0/);
      await evalPage(`(function () {
        window.__hostNode = document.querySelector('#hostList .host-card');
        window.__hostMutations = 0;
        window.__versionMutations = 0;
        window.__observer = new MutationObserver(function () { window.__hostMutations++; });
        window.__observer.observe(document.getElementById('hostList'), { childList: true, subtree: true, characterData: true, attributes: true });
        window.__vobserver = new MutationObserver(function () { window.__versionMutations++; });
        window.__vobserver.observe(document.getElementById('versionText'), { childList: true, subtree: true, characterData: true });
        return true;
      })()`);
      // 完全相同的 state 连续推送：不产生 DOM 变更，主机卡片节点保持同一引用。
      await pushState(JSON.parse(JSON.stringify(s1)));
      await pushState(JSON.parse(JSON.stringify(s1)));
      await sleep(40);
      assert.equal(await evalPage("window.__hostMutations"), 0);
      assert.equal(await evalPage("window.__versionMutations"), 0);
      assert.equal(await evalPage("document.querySelector('#hostList .host-card') === window.__hostNode"), true);
      // 只改版本号：设置区更新，但主机列表不重建。
      const s2 = JSON.parse(JSON.stringify(s1));
      s2.version = "2.0";
      await pushState(s2);
      await sleep(40);
      assert.equal(await evalPage("window.__hostMutations"), 0);
      assert.equal(await evalPage("document.querySelector('#hostList .host-card') === window.__hostNode"), true);
      assert.match(await text("#versionText"), /App v2\.0/);
      assert.ok((await evalPage("window.__versionMutations")) > 0);
      // 主机健康变化：主机列表才重建。
      const s3 = JSON.parse(JSON.stringify(s2));
      s3.hosts[0].health = "探测失败";
      await pushState(s3);
      await sleep(40);
      assert.ok((await evalPage("window.__hostMutations")) > 0);
      assert.equal(await evalPage("document.querySelector('#hostList .host-card') === window.__hostNode"), false);
      assert.match(await text("#hostList"), /探测失败/);
    });
  } finally {
    await cleanup(browser, cdp);
  }

  if (failures.length) {
    console.error(`H5 回归失败：${failures.length} 项失败，${passed} 项通过`);
    process.exitCode = 1;
  } else {
    console.log(`H5 回归通过：${passed} 项（真实 Chrome 无头 DOM）`);
  }
}

main().catch((e) => {
  console.error(e && e.stack ? e.stack : String(e));
  process.exit(1);
});
