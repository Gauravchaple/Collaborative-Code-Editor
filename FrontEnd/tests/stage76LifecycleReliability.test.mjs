import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  cleanupPeerState,
  evaluateOfferGlare,
  isPolitePeer,
  resolveActiveLocalTracks
} from '../src/utils/webrtcSignal.js';
import { WebSocketService } from '../src/services/websocketService.js';
import {
  createCodeSyncDebouncer,
  getWorkspacePermissions
} from '../src/utils/codeSync.js';
import { exitRoomSession } from '../src/utils/roomLifecycle.js';
import {
  classifyAuthInitError,
  evaluateUnauthorizedHttpResponse,
  navigateToLoginWithoutReload
} from '../src/utils/authSession.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const FRONTEND_SRC_DIR = path.resolve(__dirname, '../src');

function makeJwt(payloadObj) {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from(JSON.stringify(payloadObj)).toString('base64url');
  return `${header}.${payload}.sig`;
}

test('AUD-15: WebRTC polite-peer glare resolution handles simultaneous offer collisions cleanly', () => {
  assert.equal(isPolitePeer('10', '20'), true);
  assert.equal(isPolitePeer('20', '10'), false);
  assert.equal(isPolitePeer('10', '10'), false);

  // Polite peer receiving colliding offer while making offer / have-local-offer rolls back
  assert.deepEqual(
    evaluateOfferGlare({ isPolite: true, makingOffer: false, signalingState: 'have-local-offer' }),
    { offerCollision: true, ignoreOffer: false, needsRollback: true }
  );

  // Impolite peer ignores colliding offer cleanly so its offer proceeds
  assert.deepEqual(
    evaluateOfferGlare({ isPolite: false, makingOffer: true, signalingState: 'stable' }),
    { offerCollision: true, ignoreOffer: true, needsRollback: false }
  );

  // Non-colliding offer accepted cleanly
  assert.deepEqual(
    evaluateOfferGlare({ isPolite: false, makingOffer: false, signalingState: 'stable' }),
    { offerCollision: false, ignoreOffer: false, needsRollback: false }
  );
});

test('AUD-15: resolveActiveLocalTracks uses latest screen/camera tracks without stale null state', () => {
  const audioTrack = { id: 'a1', kind: 'audio', readyState: 'live' };
  const camTrack = { id: 'v1', kind: 'video', readyState: 'live' };
  const screenTrack = { id: 's1', kind: 'video', readyState: 'live' };

  const localStream = { getTracks: () => [audioTrack, camTrack] };
  const screenStream = { getVideoTracks: () => [screenTrack] };

  const cameraOnly = resolveActiveLocalTracks({ screenStream: null, localStream });
  assert.deepEqual(cameraOnly.map((t) => t.track.id), ['a1', 'v1']);

  const withScreen = resolveActiveLocalTracks({ screenStream, localStream });
  assert.deepEqual(withScreen.map((t) => t.track.id), ['a1', 's1']);
});

test('AUD-15: cleanupPeerState clears peer connections, pending ICE candidates, offer flags, and remote streams on USER_LEFT', () => {
  let closed = false;
  let stoppedRemoteTrack = false;
  const peerConnections = new Map([['2', { close: () => { closed = true; } }]]);
  const pendingCandidates = new Map([['2', [{ candidate: 'c1' }]], ['3', [{ candidate: 'c2' }]]]);
  const makingOffers = new Map([['2', true], ['3', false]]);
  const ignoringOffers = new Map([['2', true]]);
  const remoteStreams = {
    '2': { getTracks: () => [{ stop: () => { stoppedRemoteTrack = true; } }] },
    '3': { getTracks: () => [] }
  };

  cleanupPeerState({
    peerId: 2,
    peerConnections,
    pendingCandidates,
    remoteStreams,
    makingOffers,
    ignoringOffers
  });

  assert.equal(closed, true);
  assert.equal(stoppedRemoteTrack, true);
  assert.equal(peerConnections.has('2'), false);
  assert.equal(pendingCandidates.has('2'), false);
  assert.equal(makingOffers.has('2'), false);
  assert.equal(ignoringOffers.has('2'), false);
  assert.equal('2' in remoteStreams, false);
  // Other peers untouched
  assert.equal(pendingCandidates.has('3'), true);
});

test('AUD-15: Stale WebSocket beforeConnect async checks are ignored when a newer connect/disconnect supersedes them', async () => {
  const jwt = makeJwt({ exp: Math.floor(Date.now() / 1000) + 3600 });
  const configs = [];
  const clients = [];

  const ws = new WebSocketService({
    tokenProvider: () => jwt,
    clientFactory: (cfg) => {
      configs.push(cfg);
      const client = {
        reconnectDelay: cfg.reconnectDelay,
        activate: () => {},
        deactivate: () => { client.deactivated = true; }
      };
      clients.push(client);
      return client;
    },
    webSocketFactory: () => ({})
  });

  let rejectMembershipCheck;
  const slowMembershipPromise = new Promise((_resolve, reject) => {
    rejectMembershipCheck = reject;
  });

  let authErrors = 0;
  let membershipErrors = 0;
  let reconnectWaits = 0;

  ws.connect('CC-ROOM01', { id: 1, fullName: 'Alice' }, {
    ensureMembership: () => slowMembershipPromise,
    onAuthError: () => { authErrors += 1; },
    onMembershipError: () => { membershipErrors += 1; },
    onReconnectWaiting: () => { reconnectWaits += 1; }
  });

  // Mark connected once so beforeConnect exercises reconnect ensureMembership path
  configs[0].onConnect = () => { ws.connected = true; ws.hasConnectedOnce = true; };
  ws.hasConnectedOnce = true;

  const beforeConnectPromise = configs[0].beforeConnect(clients[0]);

  // Supersede connection attempt before async ensureMembership resolves/rejects
  ws.disconnect('CC-ROOM01', { id: 1 });
  ws.connect('CC-ROOM02', { id: 1, fullName: 'Alice' }, {
    ensureMembership: async () => true
  });

  rejectMembershipCheck({ response: { status: 403 } });
  await beforeConnectPromise;

  assert.equal(authErrors, 0);
  assert.equal(membershipErrors, 0);
  assert.equal(reconnectWaits, 0);
  assert.equal(ws.terminatedByError, false);
  assert.equal(clients[0].deactivated, true);
});

test('AUD-15: Pending debounced code sync flushes cleanly on save and before room exit disconnect', async () => {
  const sent = [];
  const debouncer = createCodeSyncDebouncer((payload) => sent.push(payload), 5000);

  debouncer.schedule(10, 'const v1 = 1;');
  debouncer.schedule(10, 'const v2 = 2;');
  debouncer.schedule(20, 'print("pending")');
  assert.equal(debouncer.getPendingCount(), 2);

  // Save on file 10 flushes only file 10 immediately
  assert.equal(debouncer.flushFile(10), true);
  assert.deepEqual(sent[0], { fileId: 10, content: 'const v2 = 2;', sequence: 1 });
  assert.equal(debouncer.getPendingCount(), 1);

  // Room exit flushes remaining pending files BEFORE wsDisconnect
  const callOrder = [];
  const res = await exitRoomSession({
    roomCode: 'cc-flush1',
    user: { id: 1 },
    beforeWsDisconnect: () => {
      debouncer.flushAll();
      callOrder.push('flushAll');
    },
    webrtcLeave: () => callOrder.push('webrtcLeave'),
    wsDisconnect: () => callOrder.push('wsDisconnect'),
    leaveRoomApi: async () => {
      callOrder.push('leaveRoomApi');
    }
  });

  assert.equal(res.left, true);
  assert.deepEqual(callOrder, ['flushAll', 'webrtcLeave', 'wsDisconnect', 'leaveRoomApi']);
  assert.equal(debouncer.getPendingCount(), 0);
  assert.deepEqual(sent[1], { fileId: 20, content: 'print("pending")', sequence: 1 });
  debouncer.cancel();
});

test('AUD-15: Guest permissions enforce read-only persistence and file-tree controls without breaking owners', () => {
  const ownerProject = { id: 1, ownerId: 5 };
  assert.deepEqual(getWorkspacePermissions(ownerProject, { id: 5 }), {
    isOwner: true,
    canSaveFiles: true,
    canManageFiles: true,
    readOnlyFiles: false
  });
  assert.deepEqual(getWorkspacePermissions(ownerProject, { id: 9 }), {
    isOwner: false,
    canSaveFiles: false,
    canManageFiles: false,
    readOnlyFiles: true
  });

  const editorSrc = fs.readFileSync(path.join(FRONTEND_SRC_DIR, 'pages/EditorPage.jsx'), 'utf8');
  const fileTreeSrc = fs.readFileSync(path.join(FRONTEND_SRC_DIR, 'components/FileTree.jsx'), 'utf8');
  const codeEditorSrc = fs.readFileSync(path.join(FRONTEND_SRC_DIR, 'components/CodeEditor.jsx'), 'utf8');

  assert.ok(editorSrc.includes('readOnly={!canManageFiles}'));
  assert.ok(editorSrc.includes('canSave={canSaveFiles}'));
  assert.ok(fileTreeSrc.includes('readOnly = false'));
  assert.ok(codeEditorSrc.includes('canSave = true'));
});

test('AUD-16: Transient failures preserve auth state and 401 SPA redirect avoids hard page reload loops', () => {
  assert.deepEqual(classifyAuthInitError(new Error('timeout')), { shouldLogout: false, isTransient: true });
  assert.deepEqual(classifyAuthInitError({ response: { status: 502 } }), { shouldLogout: false, isTransient: true });

  const replacedUrls = [];
  let popstateEvents = 0;
  const fakeWindow = {
    location: { pathname: '/dashboard' },
    history: { replaceState: (_s, _t, url) => replacedUrls.push(url) },
    dispatchEvent: () => { popstateEvents += 1; }
  };

  // Already on /login never re-navigates
  assert.equal(navigateToLoginWithoutReload({ ...fakeWindow, location: { pathname: '/login' } }), false);
  // Protected route uses History API instead of hard reload
  assert.equal(navigateToLoginWithoutReload(fakeWindow), true);
  assert.deepEqual(replacedUrls, ['/login']);

  const apiSrc = fs.readFileSync(path.join(FRONTEND_SRC_DIR, 'services/api.js'), 'utf8');
  assert.equal(/window\.location\.href|window\.location\.reload/.test(apiSrc), false);
});
