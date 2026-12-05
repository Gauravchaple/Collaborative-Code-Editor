import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  formatSafeErrorDetail,
  isDirectedSignalForUser
} from '../src/utils/webrtcSignal.js';
import { WebSocketService } from '../src/services/websocketService.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const FRONTEND_SRC_DIR = path.resolve(__dirname, '../src');

class FakeStompClient {
  constructor(config) {
    this.config = config;
    this.subscriptions = [];
    this.unsubscribed = [];
    this.published = [];
  }

  activate() {
    this.config.onConnect?.();
  }

  deactivate() {}

  subscribe(destination, callback) {
    const entry = { destination, callback };
    this.subscriptions.push(entry);
    return {
      unsubscribe: () => {
        this.unsubscribed.push(destination);
      }
    };
  }

  publish(frame) {
    this.published.push(frame);
  }
}

test('AUD-11: WebSocketService subscribes to /user/queue/room/{code}/call and cleans up on disconnect', () => {
  const validExp = Math.floor(Date.now() / 1000) + 3600;
  const fakeJwt = `hdr.${Buffer.from(JSON.stringify({ exp: validExp })).toString('base64url')}.sig`;
  let createdClient = null;

  const ws = new WebSocketService({
    tokenProvider: () => fakeJwt,
    clientFactory: (cfg) => {
      createdClient = new FakeStompClient(cfg);
      return createdClient;
    },
    webSocketFactory: () => ({})
  });

  const receivedSignals = [];
  ws.addCallSignalListener((signal) => receivedSignals.push(signal));

  const started = ws.connect('cc-123456', { id: 2, fullName: 'Bob' }, {});
  assert.equal(started, true);

  const destinations = createdClient.subscriptions.map((s) => s.destination);
  assert.ok(destinations.includes('/topic/room/CC-123456/call'));
  assert.ok(destinations.includes('/user/queue/room/CC-123456/call'));

  const userQueueSub = createdClient.subscriptions.find(
    (s) => s.destination === '/user/queue/room/CC-123456/call'
  );
  userQueueSub.callback({
    body: JSON.stringify({ type: 'OFFER', senderId: 1, targetId: 2, sdp: 'v=0' })
  });

  assert.equal(receivedSignals.length, 1);
  assert.equal(receivedSignals[0].type, 'OFFER');
  assert.equal(receivedSignals[0].targetId, 2);

  ws.disconnect('CC-123456', { id: 2 });
  assert.ok(createdClient.unsubscribed.includes('/topic/room/CC-123456/call'));
  assert.ok(createdClient.unsubscribed.includes('/user/queue/room/CC-123456/call'));
});

test('AUD-11: isDirectedSignalForUser enforces strict recipient matching for OFFER/ANSWER/ICE_CANDIDATE', () => {
  assert.equal(isDirectedSignalForUser({ type: 'OFFER', senderId: 1, targetId: 2 }, '2'), true);
  assert.equal(isDirectedSignalForUser({ type: 'ANSWER', senderId: 1, receiverId: 2 }, '2'), true);
  assert.equal(isDirectedSignalForUser({ type: 'ICE_CANDIDATE', senderId: 1, targetId: 3 }, '2'), false);
  // Missing target on directed signal must be dropped
  assert.equal(isDirectedSignalForUser({ type: 'OFFER', senderId: 1 }, '2'), false);
  assert.equal(isDirectedSignalForUser({ type: 'ICE_CANDIDATE', senderId: 1 }, '2'), false);
  // Broadcast/room call notifications remain allowed
  assert.equal(isDirectedSignalForUser({ type: 'CALL_STARTED', senderId: 1 }, '2'), true);
  assert.equal(isDirectedSignalForUser({ type: 'MEDIA_STATE_CHANGED', senderId: 1 }, '2'), true);
});

test('AUD-14: formatSafeErrorDetail masks tokens and status objects without leaking raw Axios objects', () => {
  assert.equal(
    formatSafeErrorDetail({ response: { status: 429 }, config: { headers: { Authorization: 'Bearer secret' } } }),
    'HTTP 429'
  );
  assert.equal(
    formatSafeErrorDetail({ name: 'Error', message: 'Failed with Authorization Bearer my.jwt.token' }),
    'Error: Failed with Authorization Bearer [REDACTED]'
  );

  // Verify Stage 7.5 touched files do not contain raw error object or peerUsername console logging
  const checkedFiles = [
    path.join(FRONTEND_SRC_DIR, 'hooks/useWebRTC.js'),
    path.join(FRONTEND_SRC_DIR, 'hooks/useScreenShare.js'),
    path.join(FRONTEND_SRC_DIR, 'hooks/useLocalMedia.js'),
    path.join(FRONTEND_SRC_DIR, 'services/websocketService.js')
  ];
  for (const filePath of checkedFiles) {
    const content = fs.readFileSync(filePath, 'utf8');
    assert.equal(content.includes('peerUsername'), content.includes('getOrCreatePeerConnection(peerIdStr, peerUsername)'));
    assert.equal(/Initiating offer to peer .*peerUsername/.test(content), false);
    assert.equal(/console\.(warn|error)\([^)]*,\s*(e|err|primaryErr)\s*\)/.test(content), false,
      `Found raw error console logging in ${path.basename(filePath)}`);
  }
});
