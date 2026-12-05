import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  sanitizeCursorColor,
  upsertRemoteCursor
} from '../src/utils/remoteCursors.js';
import { WebSocketService } from '../src/services/websocketService.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const FRONTEND_DIR = path.resolve(__dirname, '..');

test('AUD-17: sanitizeCursorColor strictly accepts #RRGGBB hex and strips invalid CSS payloads on send and receive', () => {
  assert.equal(sanitizeCursorColor('#4ADE80'), '#4ade80');
  assert.equal(sanitizeCursorColor('  #60a5fa '), '#60a5fa');
  assert.equal(sanitizeCursorColor('javascript:alert(1)'), null);
  assert.equal(sanitizeCursorColor('red; expression(1)'), null);
  assert.equal(sanitizeCursorColor('#fff'), null);
  assert.equal(sanitizeCursorColor(null), null);

  const published = [];
  const ws = new WebSocketService({
    tokenProvider: () => null,
    clientFactory: () => ({}),
    webSocketFactory: () => ({})
  });
  ws.connected = true;
  ws.client = { publish: (frame) => published.push(frame) };

  ws.sendCursorMove('CC-123456', { id: 1, fullName: 'Alice' }, 10, 2, 5, 'javascript:alert(1)');
  ws.sendCursorMove('CC-123456', { id: 1, fullName: 'Alice' }, 10, 2, 5, '#4ADE80');

  assert.equal(JSON.parse(published[0].body).userColor, null);
  assert.equal(JSON.parse(published[1].body).userColor, '#4ade80');

  const cursors = upsertRemoteCursor({}, {
    type: 'CURSOR_MOVE',
    senderId: 2,
    sender: 'Bob',
    fileId: 10,
    lineNumber: 3,
    column: 4,
    userColor: 'url(javascript:evil)'
  }, { id: 1 });
  assert.ok(/^#[0-9a-f]{6}$/i.test(cursors['2'].color));
});

test('AUD-17: Vite build config defines manual vendor chunks and App lazy-loads EditorPage', () => {
  const viteCfg = fs.readFileSync(path.join(FRONTEND_DIR, 'vite.config.js'), 'utf8');
  const appSrc = fs.readFileSync(path.join(FRONTEND_DIR, 'src/App.jsx'), 'utf8');

  assert.ok(viteCfg.includes('manualChunks'));
  assert.ok(viteCfg.includes('vendor-monaco'));
  assert.ok(viteCfg.includes('vendor-realtime'));
  assert.ok(viteCfg.includes('vendor-react'));
  assert.ok(appSrc.includes('lazy(() =>'));
  assert.ok(appSrc.includes('<Suspense'));
});
