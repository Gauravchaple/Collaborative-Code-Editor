import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import net from 'node:net';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright-core';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const FRONTEND_DIR = path.resolve(__dirname, '..');
const DIST_DIR = path.join(FRONTEND_DIR, 'dist');

function makeJwt(sub, expOffsetSec = 3600) {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from(
    JSON.stringify({ sub, exp: Math.floor(Date.now() / 1000) + expOffsetSec })
  ).toString('base64url');
  return `${header}.${payload}.mock-sig`;
}

function findBrowserExecutable() {
  const candidates = [
    process.env.CHROME_PATH,
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    '/usr/bin/google-chrome'
  ].filter(Boolean);
  return candidates.find((p) => fs.existsSync(p)) || null;
}

function getFreePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.unref();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => {
      const { port } = srv.address();
      srv.close(() => resolve(port));
    });
  });
}

async function waitForServerReady(url, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(url);
      if (res.ok) return;
    } catch {
      // Retry until ready
    }
    await new Promise((r) => setTimeout(r, 150));
  }
  throw new Error(`Timed out waiting for Vite preview server at ${url}`);
}

const MONACO_CDN_STUB = `
(() => {
  if (window.monaco && window.monaco.editor && window.monaco.editor.createModel) {
    return;
  }
  class MockRange {
    constructor(sLine, sCol, eLine, eCol) {
      this.startLineNumber = sLine;
      this.startColumn = sCol;
      this.endLineNumber = eLine;
      this.endColumn = eCol;
    }
  }
  const models = new Map();
  function makeModel(value, language, uri) {
    let val = value ?? '';
    const modelObj = {
      uri: uri || { path: 'inmemory://model/1' },
      _language: language || 'plaintext',
      getValue() { return val; },
      setValue(v) { val = v ?? ''; },
      getFullModelRange() { return new MockRange(1, 1, 1, 1); },
      dispose() {}
    };
    if (uri?.path) {
      models.set(uri.path, modelObj);
    }
    return modelObj;
  }
  class MockMonacoEditor {
    constructor(container, opts) {
      this._container = container;
      this._model = opts?.model || makeModel(opts?.value ?? '', opts?.language, null);
      this._value = this._model.getValue();
      this._changeListeners = [];
      this._cursorListeners = [];
      this._actions = [];
      this._decorations = [];
      const textarea = document.createElement('textarea');
      textarea.setAttribute('data-testid', 'mock-monaco-editor');
      textarea.setAttribute('aria-label', 'Code Editor');
      textarea.style.width = '100%';
      textarea.style.height = '100%';
      textarea.value = this._value;
      textarea.addEventListener('input', () => {
        this._value = textarea.value;
        this._model.setValue(this._value);
        this._changeListeners.forEach((cb) => cb({ changes: [] }));
      });
      textarea.addEventListener('keydown', (e) => {
        if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
          e.preventDefault();
          const saveAction = this._actions.find((a) => a.id === 'codecollab.saveActiveFile');
          if (saveAction) saveAction.run();
        }
      });
      this._textarea = textarea;
      container.innerHTML = '';
      container.appendChild(textarea);
    }
    getValue() { return this._value; }
    setValue(next) {
      this._value = next ?? '';
      this._model?.setValue(this._value);
      if (this._textarea && this._textarea.value !== this._value) {
        this._textarea.value = this._value;
      }
    }
    executeEdits(_source, edits) {
      if (Array.isArray(edits) && edits.length > 0 && typeof edits[0].text === 'string') {
        this.setValue(edits[0].text);
      }
      return true;
    }
    pushUndoStop() {}
    saveViewState() { return null; }
    restoreViewState() {}
    revealLine() {}
    getOption() { return false; }
    getModel() { return this._model; }
    setModel(m) {
      this._model = m;
      this.setValue(m?.getValue?.() ?? '');
    }
    updateOptions() {}
    layout() {}
    dispose() { this._container.innerHTML = ''; }
    onDidChangeModelContent(cb) {
      this._changeListeners.push(cb);
      return { dispose: () => {} };
    }
    onDidChangeCursorPosition(cb) {
      this._cursorListeners.push(cb);
      return { dispose: () => {} };
    }
    addAction(action) {
      this._actions.push(action);
      return { dispose: () => {} };
    }
    deltaDecorations(_prev, next) {
      this._decorations = next || [];
      return this._decorations.map((_, idx) => 'dec-' + idx);
    }
  }
  const monacoObj = {
    KeyMod: { CtrlCmd: 2048 },
    KeyCode: { KeyS: 49 },
    Range: MockRange,
    Uri: { parse: (s) => ({ path: String(s || '') }) },
    editor: {
      EditorOption: { readOnly: 'readOnly' },
      defineTheme() {},
      setTheme() {},
      setModelLanguage(m, lang) { if (m) m._language = lang; },
      getModel(uri) { return uri?.path ? models.get(uri.path) || null : null; },
      createModel(val, lang, uri) { return makeModel(val, lang, uri); },
      onDidChangeMarkers() { return { dispose: () => {} }; },
      getModelMarkers() { return []; },
      create(dom, opts) { return new MockMonacoEditor(dom, opts); }
    }
  };
  window.monaco = monacoObj;
  const req = function(_deps, onLoad) {
    if (typeof onLoad === 'function') {
      queueMicrotask(() => onLoad(monacoObj));
    }
  };
  req.config = function() {};
  window.require = req;
})();
`;

function parseStompFrames(rawSockJsData) {
  const text = String(rawSockJsData || '');
  let frames;
  if (text.startsWith('[')) {
    frames = JSON.parse(text);
  } else if (text.startsWith('a[')) {
    frames = JSON.parse(text.slice(1));
  } else {
    return [];
  }
  return frames.map((frameStr) => {
    const clean = String(frameStr).replace(/\u0000+$/g, '');
    const splitIdx = clean.indexOf('\n\n');
    const head = splitIdx >= 0 ? clean.slice(0, splitIdx) : clean;
    const body = splitIdx >= 0 ? clean.slice(splitIdx + 2) : '';
    const lines = head.split('\n');
    const command = lines[0]?.trim() || '';
    const headers = {};
    for (let i = 1; i < lines.length; i += 1) {
      const colonIdx = lines[i].indexOf(':');
      if (colonIdx > 0) {
        headers[lines[i].slice(0, colonIdx)] = lines[i].slice(colonIdx + 1);
      }
    }
    return { command, headers, body };
  });
}

function encodeSockJsStompFrame(command, headers = {}, body = '') {
  const headerLines = Object.entries(headers).map(([k, v]) => `${k}:${v}`);
  const rawFrame = `${command}\n${headerLines.join('\n')}\n\n${body}\u0000`;
  return `a${JSON.stringify([rawFrame])}`;
}

async function installWebRtcBrowserStubs(page) {
  await page.addInitScript(() => {
    window.__webrtcMetrics = {
      createdPeers: 0,
      closedPeers: 0,
      stoppedTracks: 0,
      setRemoteDescriptionCount: 0,
      addedIceCandidates: [],
      peerInstances: []
    };

    class FakeRTCPeerConnection {
      constructor() {
        this.signalingState = 'stable';
        this.connectionState = 'connected';
        this.iceConnectionState = 'connected';
        this.localDescription = null;
        this.remoteDescription = null;
        this.closed = false;
        this.ontrack = null;
        this.onicecandidate = null;
        this.onconnectionstatechange = null;
        this.oniceconnectionstatechange = null;
        window.__webrtcMetrics.createdPeers += 1;
        window.__webrtcMetrics.peerInstances.push(this);
      }
      addTrack() {}
      getSenders() { return []; }
      async createOffer() {
        return { type: 'offer', sdp: 'v=0\r\nmock-offer-sdp' };
      }
      async createAnswer() {
        return { type: 'answer', sdp: 'v=0\r\nmock-answer-sdp' };
      }
      async setLocalDescription(desc) {
        this.localDescription = desc;
        if (desc?.type === 'offer') {
          this.signalingState = 'have-local-offer';
          queueMicrotask(() => {
            this.onicecandidate?.({ candidate: { candidate: 'candidate:1 1 UDP 1 127.0.0.1 9999 typ host' } });
          });
        } else if (desc?.type === 'rollback' || desc?.type === 'answer') {
          this.signalingState = 'stable';
        }
      }
      async setRemoteDescription(desc) {
        this.remoteDescription = desc;
        this.signalingState = desc?.type === 'offer' ? 'have-remote-offer' : 'stable';
        window.__webrtcMetrics.setRemoteDescriptionCount += 1;
      }
      async addIceCandidate(cand) {
        window.__webrtcMetrics.addedIceCandidates.push(cand);
      }
      close() {
        if (!this.closed) {
          this.closed = true;
          this.signalingState = 'closed';
          window.__webrtcMetrics.closedPeers += 1;
        }
      }
    }

    window.RTCPeerConnection = FakeRTCPeerConnection;
    window.RTCSessionDescription = function (d) { return d; };
    window.RTCIceCandidate = function (c) { return c; };

    const origStop = MediaStreamTrack.prototype.stop;
    MediaStreamTrack.prototype.stop = function () {
      if (this.readyState !== 'ended') {
        window.__webrtcMetrics.stoppedTracks += 1;
      }
      return origStop.call(this);
    };
  });
}

async function setupBrowserTestEnv(page, options = {}) {
  const apiLog = [];
  const stompLog = [];
  const activeWsSockets = new Set();
  const subscriptionIds = new Map();
  let msgSeq = 1;

  await page.addInitScript({ content: MONACO_CDN_STUB });

  await page.route('**/cdn.jsdelivr.net/**', async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/javascript',
      body: MONACO_CDN_STUB
    });
  });

  await page.route('**/ws/info*', async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        websocket: true,
        origins: ['*:*'],
        cookie_needed: false,
        entropy: 123456
      })
    });
  });

  await page.routeWebSocket(/\/ws\/.*\/websocket/, (ws) => {
    activeWsSockets.add(ws);
    ws.send('o');

    ws.onMessage((raw) => {
      const frames = parseStompFrames(raw);
      for (const frame of frames) {
        if (!frame.command) continue;
        stompLog.push(frame);
        if (frame.command === 'CONNECT' || frame.command === 'STOMP') {
          ws.send(encodeSockJsStompFrame('CONNECTED', {
            version: '1.2',
            'user-name': options.wsUsername || 'alice@codecollab.io'
          }));
        } else if (frame.command === 'SUBSCRIBE') {
          if (frame.headers.destination && frame.headers.id) {
            subscriptionIds.set(frame.headers.destination, frame.headers.id);
          }
        } else if (frame.command === 'DISCONNECT') {
          if (frame.headers.receipt) {
            ws.send(encodeSockJsStompFrame('RECEIPT', { 'receipt-id': frame.headers.receipt }));
          }
        }
      }
    });

    ws.onClose(() => {
      activeWsSockets.delete(ws);
    });
  });

  await page.route('**/api/**', async (route) => {
    const req = route.request();
    const url = new URL(req.url());
    const pathname = url.pathname;
    const method = req.method();
    let body = null;
    try {
      body = req.postDataJSON();
    } catch {
      body = req.postData() || null;
    }
    const entry = {
      method,
      pathname,
      auth: req.headers()['authorization'] || null,
      body
    };
    apiLog.push(entry);

    if (options.apiHandler) {
      const handled = await options.apiHandler(route, entry, apiLog);
      if (handled !== false) return;
    }

    await route.fulfill({
      status: 404,
      contentType: 'application/json',
      body: JSON.stringify({ success: false, message: 'Unhandled mocked route: ' + pathname })
    });
  });

  return {
    apiLog,
    stompLog,
    pushStompMessage(destination, bodyObj) {
      const subId = subscriptionIds.get(destination) || 'sub-0';
      const frame = encodeSockJsStompFrame('MESSAGE', {
        destination,
        subscription: subId,
        'message-id': `msg-${msgSeq++}`,
        'content-type': 'application/json'
      }, JSON.stringify(bodyObj));
      for (const ws of activeWsSockets) {
        ws.send(frame);
      }
    }
  };
}

let previewProc;
let baseUrl;
let browser;

test.describe('Stage 7.8 Browser E2E Integration Tests (Chromium + React + Vite Preview)', () => {
  test.before(async () => {
    assert.ok(fs.existsSync(DIST_DIR), 'FrontEnd/dist must be built before running browser E2E tests (run npm run build first)');
    const exe = findBrowserExecutable();
    assert.ok(exe, 'Chrome/Edge executable must exist on host to run browser integration tests');

    const port = await getFreePort();
    baseUrl = `http://127.0.0.1:${port}`;
    const viteBin = path.join(FRONTEND_DIR, 'node_modules', 'vite', 'bin', 'vite.js');
    previewProc = spawn(process.execPath, [viteBin, 'preview', '--host', '127.0.0.1', '--port', String(port), '--strictPort'], {
      cwd: FRONTEND_DIR,
      stdio: 'ignore'
    });
    await waitForServerReady(baseUrl);

    browser = await chromium.launch({
      executablePath: exe,
      headless: true,
      args: [
        '--no-sandbox',
        '--disable-gpu',
        '--use-fake-ui-for-media-stream',
        '--use-fake-device-for-media-stream'
      ]
    });
  });

  test.after(async () => {
    await browser?.close().catch(() => {});
    if (previewProc && !previewProc.killed) {
      previewProc.kill('SIGTERM');
    }
  });

  test('Authentication, protected routes, and JWT single-storage policy in localStorage', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const validToken = makeJwt('alice@codecollab.io');

    await setupBrowserTestEnv(page, {
      apiHandler: async (route, { method, pathname }) => {
        if (method === 'POST' && pathname === '/api/auth/login') {
          await route.fulfill({
            status: 200,
            contentType: 'application/json',
            body: JSON.stringify({
              success: true,
              data: {
                token: validToken,
                tokenType: 'Bearer',
                userId: 1,
                fullName: 'Alice Owner',
                email: 'alice@codecollab.io',
                role: 'ROLE_USER'
              }
            })
          });
          return true;
        }
        if (method === 'GET' && pathname === '/api/projects') {
          await route.fulfill({
            status: 200,
            contentType: 'application/json',
            body: JSON.stringify({
              success: true,
              data: [{ id: 10, name: 'Demo Repo', description: 'Main repo', ownerId: 1, fileCount: 1, updatedAt: new Date().toISOString() }]
            })
          });
          return true;
        }
        return false;
      }
    });

    await page.goto(`${baseUrl}/dashboard`);
    await page.waitForURL('**/login');

    await page.fill('input[type="email"]', 'alice@codecollab.io');
    await page.fill('input[type="password"]', 'StrongPass123!');
    await page.click('button[type="submit"]');

    await page.waitForURL('**/dashboard');
    await page.getByText('Demo Repo').waitFor({ state: 'visible' });

    const storageState = await page.evaluate(() => ({
      token: localStorage.getItem('token'),
      userRaw: localStorage.getItem('user')
    }));
    assert.equal(storageState.token, validToken);
    const parsedUser = JSON.parse(storageState.userRaw);
    assert.equal(parsedUser.token, undefined);
    assert.equal(parsedUser.tokenType, undefined);
    assert.equal(parsedUser.email, 'alice@codecollab.io');

    await context.close();
  });

  test('Transient 503 preserves valid session while 401/expired JWT cleanly clears session and redirects to /login', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const validToken = makeJwt('alice@codecollab.io');
    let failProjectsWith401 = false;

    await setupBrowserTestEnv(page, {
      apiHandler: async (route, { method, pathname }) => {
        if (method === 'GET' && pathname === '/api/users/me') {
          await route.fulfill({ status: 503, contentType: 'application/json', body: JSON.stringify({ message: 'Transient unavailable' }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/projects') {
          if (failProjectsWith401) {
            await route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ success: false, message: 'Expired session' }) });
          } else {
            await route.fulfill({
              status: 200,
              contentType: 'application/json',
              body: JSON.stringify({
                success: true,
                data: [{ id: 10, name: 'Resilient Repo', description: 'Ok', ownerId: 1, fileCount: 1, updatedAt: new Date().toISOString() }]
              })
            });
          }
          return true;
        }
        return false;
      }
    });

    await page.addInitScript(({ token }) => {
      localStorage.setItem('token', token);
      localStorage.setItem('user', JSON.stringify({ id: 1, userId: 1, fullName: 'Alice', email: 'alice@codecollab.io' }));
    }, { token: validToken });

    // Step 1: 503 on /users/me keeps Alice logged in
    await page.goto(`${baseUrl}/dashboard`);
    await page.getByText('Resilient Repo').waitFor({ state: 'visible' });
    assert.equal(await page.evaluate(() => localStorage.getItem('token')), validToken);

    // Step 2: Subsequent 401 logs out cleanly & returns to /login
    failProjectsWith401 = true;
    await page.goto(`${baseUrl}/dashboard`);
    await page.waitForURL('**/login');

    const cleared = await page.evaluate(() => ({
      token: localStorage.getItem('token'),
      user: localStorage.getItem('user')
    }));
    assert.equal(cleared.token, null);
    assert.equal(cleared.user, null);

    await context.close();
  });

  test('Owner workspace flushes pending debounced STOMP code sync before REST Save and applies incoming remote edits', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const ownerToken = makeJwt('alice@codecollab.io');
    const eventTimeline = [];

    const env = await setupBrowserTestEnv(page, {
      wsUsername: 'alice@codecollab.io',
      apiHandler: async (route, { method, pathname, body }) => {
        eventTimeline.push(`HTTP:${method}:${pathname}`);
        if (method === 'GET' && pathname === '/api/users/me') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 1, userId: 1, fullName: 'Alice Owner', email: 'alice@codecollab.io' } }) });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { roomCode: 'CC-123456', projectId: 10, projectName: 'Owner Workspace' } }) });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms/CC-123456/join') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { roomCode: 'CC-123456', projectId: 10, projectName: 'Owner Workspace' } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/project') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 10, name: 'Owner Workspace', ownerId: 1 } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/files') {
          await route.fulfill({
            status: 200,
            contentType: 'application/json',
            body: JSON.stringify({
              success: true,
              data: [{ id: 5, fileName: 'Main.java', filePath: '/Main.java', content: 'class Main {}', language: 'java', isDirectory: false, projectId: 10 }]
            })
          });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/call/participants') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: '[]' });
          return true;
        }
        if (method === 'PUT' && pathname === '/api/files/5') {
          await route.fulfill({
            status: 200,
            contentType: 'application/json',
            body: JSON.stringify({
              success: true,
              data: { id: 5, fileName: 'Main.java', filePath: '/Main.java', content: body.content, language: 'java', isDirectory: false, projectId: 10 }
            })
          });
          return true;
        }
        return false;
      }
    });

    await page.addInitScript(({ token }) => {
      localStorage.setItem('token', token);
      localStorage.setItem('user', JSON.stringify({ id: 1, userId: 1, fullName: 'Alice Owner', email: 'alice@codecollab.io' }));
    }, { token: ownerToken });

    await page.goto(`${baseUrl}/editor/10`);
    const textarea = page.locator('[data-testid="mock-monaco-editor"]');
    await textarea.waitFor({ state: 'visible' });

    // Verify owner UI shows Save button and hides Read-Only Access badge
    await page.locator('button[title="Save File (Ctrl+S)"]').waitFor({ state: 'visible' });
    assert.equal(await page.getByText('Read-Only Access').count(), 0);

    // Wait until STOMP SUBSCRIBE completes
    await page.waitForFunction(() => true);
    await new Promise((r) => setTimeout(r, 250));

    // Type edit and click Save immediately (< 250ms debounce) so flushFile triggers BEFORE PUT
    await textarea.fill('class Main { int x = 42; }');
    await page.click('button[title="Save File (Ctrl+S)"]');

    await page.waitForFunction(() => true);
    await new Promise((r) => setTimeout(r, 150));

    const codeSyncFrameIndex = env.stompLog.findIndex(
      (f) => f.command === 'SEND' && f.headers.destination === '/app/room/CC-123456/code'
    );
    assert.ok(codeSyncFrameIndex >= 0, 'Pending debounced CODE_SYNC frame must flush on Save');
    const flushedPayload = JSON.parse(env.stompLog[codeSyncFrameIndex].body);
    assert.equal(flushedPayload.content, 'class Main { int x = 42; }');

    const putCall = env.apiLog.find((c) => c.method === 'PUT' && c.pathname === '/api/files/5');
    assert.ok(putCall, 'Owner Save must issue PUT /api/files/5');
    assert.equal(putCall.body.content, 'class Main { int x = 42; }');

    // Push incoming remote edit from peer userId 2 via STOMP /topic/room/CC-123456/code
    env.pushStompMessage('/topic/room/CC-123456/code', {
      type: 'CODE_CHANGE',
      senderId: 2,
      fileId: 5,
      content: 'class Main { int remoteSynced = 99; }',
      sequence: 10
    });
    await page.waitForFunction(
      () => document.querySelector('[data-testid="mock-monaco-editor"]')?.value?.includes('remoteSynced')
    );

    await context.close();
  });

  test('Guest read-only workspace shows read-only badges, hides write controls, and fires zero write HTTP requests', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const guestToken = makeJwt('bob@codecollab.io');

    const env = await setupBrowserTestEnv(page, {
      wsUsername: 'bob@codecollab.io',
      apiHandler: async (route, { method, pathname }) => {
        if (method === 'GET' && pathname === '/api/users/me') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 2, userId: 2, fullName: 'Bob Guest', email: 'bob@codecollab.io' } }) });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms/CC-123456/join') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { roomCode: 'CC-123456', projectId: 10, projectName: 'Alice Repo' } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/project') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 10, name: 'Alice Repo', ownerId: 1 } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/files') {
          await route.fulfill({
            status: 200,
            contentType: 'application/json',
            body: JSON.stringify({
              success: true,
              data: [{ id: 5, fileName: 'Main.java', filePath: '/Main.java', content: 'class Main {}', language: 'java', isDirectory: false, projectId: 10 }]
            })
          });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/call/participants') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: '[]' });
          return true;
        }
        return false;
      }
    });

    await page.addInitScript(({ token }) => {
      localStorage.setItem('token', token);
      localStorage.setItem('user', JSON.stringify({ id: 2, userId: 2, fullName: 'Bob Guest', email: 'bob@codecollab.io' }));
    }, { token: guestToken });

    await page.goto(`${baseUrl}/editor/room/cc-123456`);
    await page.getByText('Read-Only Access').waitFor({ state: 'visible' });
    await page.getByText('READ-ONLY', { exact: true }).waitFor({ state: 'visible' });

    assert.equal(await page.locator('button[title="Save File (Ctrl+S)"]').count(), 0);
    assert.equal(await page.locator('button[title="New File"]').count(), 0);
    assert.equal(await page.locator('button[title="New Folder"]').count(), 0);

    // Attempt Ctrl+S in guest editor: must trigger ZERO PUT/POST/DELETE file write requests
    const textarea = page.locator('[data-testid="mock-monaco-editor"]');
    await textarea.focus();
    await page.keyboard.press('Control+s');
    await new Promise((r) => setTimeout(r, 150));

    const writeCalls = env.apiLog.filter(
      (c) => (c.method === 'PUT' || c.method === 'DELETE' || c.method === 'POST') && c.pathname.includes('/files')
    );
    assert.equal(writeCalls.length, 0, 'Guest session must never send file write HTTP calls');

    await context.close();
  });

  test('Failed room leave on Cancel keeps room active and reconnects STOMP, then successful leave exits cleanly', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const token = makeJwt('bob@codecollab.io');
    let failNextLeave = true;

    const env = await setupBrowserTestEnv(page, {
      wsUsername: 'bob@codecollab.io',
      apiHandler: async (route, { method, pathname }) => {
        if (method === 'GET' && pathname === '/api/users/me') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 2, userId: 2, fullName: 'Bob Guest', email: 'bob@codecollab.io' } }) });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms/CC-123456/join') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { roomCode: 'CC-123456', projectId: 10, projectName: 'Alice Repo' } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/project') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 10, name: 'Alice Repo', ownerId: 1 } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/files') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: [{ id: 5, fileName: 'Main.java', filePath: '/Main.java', content: 'class Main {}', language: 'java', isDirectory: false, projectId: 10 }] }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/call/participants') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: '[]' });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms/CC-123456/leave') {
          if (failNextLeave) {
            await route.fulfill({ status: 500, contentType: 'application/json', body: JSON.stringify({ success: false, message: 'Temporary DB failure' }) });
          } else {
            await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true }) });
          }
          return true;
        }
        if (method === 'GET' && pathname === '/api/projects') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: [] }) });
          return true;
        }
        return false;
      }
    });

    await page.addInitScript(({ t }) => {
      localStorage.setItem('token', t);
      localStorage.setItem('user', JSON.stringify({ id: 2, userId: 2, fullName: 'Bob Guest', email: 'bob@codecollab.io' }));
      window.confirm = () => false; // User clicks Cancel when leave fails
    }, { t: token });

    await page.goto(`${baseUrl}/editor/room/CC-123456`);
    await page.locator('[data-testid="mock-monaco-editor"]').waitFor({ state: 'visible' });
    await new Promise((r) => setTimeout(r, 250));

    const connectCountBefore = env.stompLog.filter((f) => f.command === 'CONNECT').length;
    assert.equal(connectCountBefore, 1);

    // Click Back to Dashboard when /leave fails and confirm=false
    await page.click('button[title="Back to Dashboard"]');
    await new Promise((r) => setTimeout(r, 350));

    assert.ok(page.url().includes('/editor/room/CC-123456'), 'User must stay in editor when cancelling failed leave');
    const connectCountAfterCancel = env.stompLog.filter((f) => f.command === 'CONNECT').length;
    assert.ok(connectCountAfterCancel >= 2, 'Cancelling failed leave must re-establish STOMP connection');

    // Retry Back to Dashboard with /leave succeeding
    failNextLeave = false;
    await page.click('button[title="Back to Dashboard"]');
    await page.waitForURL('**/dashboard');

    await context.close();
  });

  test('WebRTC call lifecycle handles directed OFFER/ANSWER/ICE signaling and closes peer connections cleanly on USER_LEFT and Leave Call', async () => {
    const context = await browser.newContext();
    const page = await context.newPage();
    await installWebRtcBrowserStubs(page);
    const aliceToken = makeJwt('alice@codecollab.io');

    const env = await setupBrowserTestEnv(page, {
      wsUsername: 'alice@codecollab.io',
      apiHandler: async (route, { method, pathname }) => {
        if (method === 'GET' && pathname === '/api/users/me') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 1, userId: 1, fullName: 'Alice Owner', email: 'alice@codecollab.io' } }) });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { roomCode: 'CC-123456', projectId: 10, projectName: 'Call Repo' } }) });
          return true;
        }
        if (method === 'POST' && pathname === '/api/rooms/CC-123456/join') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { roomCode: 'CC-123456', projectId: 10, projectName: 'Call Repo' } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/project') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: { id: 10, name: 'Call Repo', ownerId: 1 } }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/files') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ success: true, data: [{ id: 5, fileName: 'Main.java', filePath: '/Main.java', content: 'class Main {}', language: 'java', isDirectory: false, projectId: 10 }] }) });
          return true;
        }
        if (method === 'GET' && pathname === '/api/rooms/CC-123456/call/participants') {
          await route.fulfill({ status: 200, contentType: 'application/json', body: '[]' });
          return true;
        }
        return false;
      }
    });

    await page.addInitScript(({ t }) => {
      localStorage.setItem('token', t);
      localStorage.setItem('user', JSON.stringify({ id: 1, userId: 1, fullName: 'Alice Owner', email: 'alice@codecollab.io' }));
    }, { t: aliceToken });

    await page.goto(`${baseUrl}/editor/10`);
    await page.locator('button[title="Toggle Real-Time Video & Audio Call"]').click();
    await page.locator('button[title="Start or Join Collaboration Call"]').click();

    // Wait for Leave Call button to confirm local media & call state started
    await page.locator('button[title="Leave Call"]').waitFor({ state: 'visible' });

    // Simulate remote peer (id 2, lower or higher — note Alice is 1, Bob is 2, 1 < 2 so Alice initiates OFFER on USER_JOINED or handles polite glare)
    env.pushStompMessage('/topic/room/CC-123456/call', {
      type: 'USER_JOINED',
      senderId: 2,
      senderName: 'Bob Guest',
      audioEnabled: true,
      videoEnabled: true
    });

    await page.waitForFunction(() => window.__webrtcMetrics.createdPeers >= 1);
    await new Promise((r) => setTimeout(r, 150));

    const offerOrCandidateFrames = env.stompLog
      .filter((f) => f.command === 'SEND' && f.headers.destination === '/app/room/CC-123456/call/signal')
      .map((f) => JSON.parse(f.body));
    const directedOffer = offerOrCandidateFrames.find((m) => m.type === 'OFFER');
    assert.ok(directedOffer, 'Must emit WebRTC OFFER signal when remote peer joins');
    assert.equal(String(directedOffer.targetId), '2');

    // Deliver directed ANSWER & ICE_CANDIDATE via private user call queue
    env.pushStompMessage('/user/queue/room/CC-123456/call', {
      type: 'ANSWER',
      senderId: 2,
      targetId: 1,
      sdp: 'v=0\r\nmock-bob-answer'
    });
    env.pushStompMessage('/user/queue/room/CC-123456/call', {
      type: 'ICE_CANDIDATE',
      senderId: 2,
      targetId: 1,
      candidate: JSON.stringify({ candidate: 'candidate:2 1 UDP 1 127.0.0.1 8888 typ host' })
    });

    await page.waitForFunction(
      () => window.__webrtcMetrics.setRemoteDescriptionCount >= 1 && window.__webrtcMetrics.addedIceCandidates.length >= 1
    );

    // Peer leaves call -> peer connection closes
    env.pushStompMessage('/topic/room/CC-123456/call', {
      type: 'USER_LEFT',
      senderId: 2
    });
    await page.waitForFunction(() => window.__webrtcMetrics.closedPeers >= 1);

    // Local user clicks Leave Call -> stops local camera/mic tracks cleanly
    await page.locator('button[title="Leave Call"]').click();
    await page.locator('button[title="Start or Join Collaboration Call"]').waitFor({ state: 'visible' });

    const finalMetrics = await page.evaluate(() => window.__webrtcMetrics);
    assert.ok(finalMetrics.stoppedTracks >= 2, 'Leaving call must stop local audio and video tracks');
    assert.ok(finalMetrics.closedPeers >= 1, 'Leaving call / USER_LEFT must close peer connections');

    await context.close();
  });
});
