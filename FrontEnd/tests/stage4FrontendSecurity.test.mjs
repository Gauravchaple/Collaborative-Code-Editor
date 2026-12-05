import test from 'node:test';
import assert from 'node:assert/strict';

import {
  WebSocketService,
  decodeJwtExpirationMs,
  isJwtExpired
} from '../src/services/websocketService.js';
import { createRoomService } from '../src/services/roomService.js';
import { createCallService } from '../src/services/callService.js';
import { isValidRoomCode, normalizeRoomCode } from '../src/utils/roomCode.js';
import {
  buildDirectedSignalTarget,
  parseCallPresencePayload,
  resolveSignalTargetId
} from '../src/utils/webrtcSignal.js';
import {
  exitRoomSession,
  formatRoomError,
  joinGuestRoom,
  joinOwnerRoom,
  joinRoomOnce,
  loadWorkspaceData,
  performAuthErrorRedirect
} from '../src/utils/roomLifecycle.js';

function createJwtWithExp(expSeconds) {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from(JSON.stringify({ sub: 'alice@example.com', exp: expSeconds })).toString('base64url');
  return `${header}.${payload}.signature`;
}

function createFakeStompHarness(options = {}) {
  const configs = [];
  const clients = [];

  const clientFactory = (config) => {
    configs.push(config);
    const subscriptions = [];
    const published = [];
    let activated = false;
    let deactivated = false;

    const client = {
      connectHeaders: { ...config.connectHeaders },
      reconnectDelay: config.reconnectDelay,
      get activated() {
        return activated;
      },
      get deactivated() {
        return deactivated;
      },
      subscriptions,
      published,
      activate() {
        activated = true;
        if (options.autoInvokeBeforeConnect) {
          Promise.resolve(config.beforeConnect?.(client)).catch(() => {});
        }
      },
      deactivate() {
        deactivated = true;
        activated = false;
      },
      subscribe(destination, handler) {
        const subRecord = {
          destination,
          handler,
          unsubscribed: false,
          unsubscribe() {
            this.unsubscribed = true;
          }
        };
        subscriptions.push(subRecord);
        return subRecord;
      },
      publish(frame) {
        published.push(frame);
      }
    };

    clients.push(client);
    return client;
  };

  return { configs, clients, clientFactory };
}

test('1. STOMP CONNECT includes Bearer JWT in connectHeaders and omits token from WS URL', async () => {
  const validExp = Math.floor(Date.now() / 1000) + 3600;
  const token = createJwtWithExp(validExp);
  const wsUrls = [];
  const harness = createFakeStompHarness();

  const service = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory,
    webSocketFactory: (url) => {
      wsUrls.push(url);
      return {};
    }
  });

  const started = service.connect('cc-6rv69m', { id: 7, fullName: 'Alice' }, {});
  assert.equal(started, true);
  assert.equal(harness.configs.length, 1);
  assert.equal(harness.configs[0].connectHeaders.Authorization, `Bearer ${token}`);

  // Invoking webSocketFactory must never append JWT or token query params
  harness.configs[0].webSocketFactory();
  assert.equal(wsUrls.length, 1);
  assert.equal(wsUrls[0], '/ws');
  assert.equal(wsUrls[0].includes('token'), false);
  assert.equal(wsUrls[0].includes(token), false);

  // Calling beforeConnect keeps Authorization updated without mutating URL
  await harness.configs[0].beforeConnect(harness.clients[0]);
  assert.equal(harness.clients[0].connectHeaders.Authorization, `Bearer ${token}`);
});

test('2. Missing or expired JWT aborts STOMP connect cleanly without activating reconnect loop', () => {
  const expiredToken = createJwtWithExp(Math.floor(Date.now() / 1000) - 60);
  assert.equal(isJwtExpired(expiredToken), true);
  assert.ok(decodeJwtExpirationMs(expiredToken) !== null);

  for (const token of [null, '', '   ', expiredToken]) {
    const harness = createFakeStompHarness();
    const authErrors = [];
    const errors = [];

    const service = new WebSocketService({
      tokenProvider: () => token,
      clientFactory: harness.clientFactory
    });

    const started = service.connect('CC-6RV69M', { id: 1, fullName: 'Bob' }, {
      onAuthError: (msg) => authErrors.push(msg),
      onError: (err) => errors.push(err)
    });

    assert.equal(started, false);
    assert.equal(harness.clients.length, 0);
    assert.equal(authErrors.length, 1);
    assert.equal(errors.length, 1);
    assert.match(authErrors[0], /missing or expired/i);
  }
});

test('3. Owner room lifecycle creates room and executes HTTP join before WS connect; deduplicates join', async () => {
  const callOrder = [];
  const roomApi = {
    async createOrGetRoom(projectId) {
      callOrder.push(`create:${projectId}`);
      return { success: true, data: { roomCode: ' cc-abc123 ' } };
    },
    async joinRoom(roomCode) {
      callOrder.push(`join:${roomCode}`);
      return { success: true, data: { roomCode, projectId: 42 } };
    }
  };

  const joinDedupMap = new Map();
  const [first, second] = await Promise.all([
    joinRoomOnce('cc-abc123', roomApi, joinDedupMap),
    joinRoomOnce('CC-ABC123', roomApi, joinDedupMap)
  ]);

  assert.equal(first.data.roomCode, 'CC-ABC123');
  assert.equal(second.data.roomCode, 'CC-ABC123');
  assert.deepEqual(callOrder, ['join:CC-ABC123']);

  const ownerOrder = [];
  const ownerApi = {
    async createOrGetRoom(projectId) {
      ownerOrder.push(`create:${projectId}`);
      return { success: true, data: { roomCode: 'cc-owner1' } };
    },
    async joinRoom(roomCode) {
      ownerOrder.push(`join:${roomCode}`);
      return { success: true, data: { roomCode, projectId: 99 } };
    }
  };

  const ownerResult = await joinOwnerRoom({
    projectId: 99,
    roomApi: ownerApi,
    joinDedupMap: new Map()
  });

  assert.equal(ownerResult.roomCode, 'CC-OWNER1');
  assert.deepEqual(ownerOrder, ['create:99', 'join:CC-OWNER1']);
});

test('4. Guest room lifecycle validates/normalizes room code and executes HTTP join', async () => {
  const joinedCodes = [];
  const roomApi = {
    async joinRoom(code) {
      joinedCodes.push(code);
      return { success: true, data: { roomCode: code, projectId: 12 } };
    }
  };

  const res = await joinGuestRoom({
    roomCode: '  cc-9xyz12  ',
    roomApi,
    joinDedupMap: new Map()
  });

  assert.equal(res.roomCode, 'CC-9XYZ12');
  assert.deepEqual(joinedCodes, ['CC-9XYZ12']);

  await assert.rejects(
    () => joinGuestRoom({ roomCode: 'invalid/room!', roomApi, joinDedupMap: new Map() }),
    /Invalid collaboration room code/
  );
  assert.equal(joinedCodes.length, 1);
});

test('5. Failed HTTP join (401/403/404/network) rejects, clears dedup entry for retry, and formats safe errors', async () => {
  const err401 = Object.assign(new Error('Unauthorized'), { response: { status: 401 } });
  const err403 = Object.assign(new Error('Forbidden'), { response: { status: 403, data: { message: 'Room closed' } } });
  const err404 = Object.assign(new Error('Not Found'), { response: { status: 404, data: { message: 'Room not found' } } });
  const errNet = Object.assign(new Error('Network Error'), { code: 'ERR_NETWORK' });

  assert.match(formatRoomError(err401), /session has expired/i);
  assert.equal(formatRoomError(err403), 'Room closed');
  assert.equal(formatRoomError(err404), 'Room not found');
  assert.match(formatRoomError(errNet), /Network error/i);

  let attempts = 0;
  const dedupMap = new Map();
  const flakyRoomApi = {
    async joinRoom() {
      attempts += 1;
      if (attempts === 1) {
        throw err403;
      }
      return { success: true, data: { roomCode: 'CC-RETRY1' } };
    }
  };

  await assert.rejects(() => joinGuestRoom({ roomCode: 'cc-retry1', roomApi: flakyRoomApi, joinDedupMap: dedupMap }));
  assert.equal(dedupMap.has('CC-RETRY1'), false);

  const retryResult = await joinGuestRoom({ roomCode: 'cc-retry1', roomApi: flakyRoomApi, joinDedupMap: dedupMap });
  assert.equal(retryResult.roomCode, 'CC-RETRY1');
  assert.equal(attempts, 2);
});

test('6. Explicit room exit calls WebRTC leave, WS disconnect (with STOMP /leave), then HTTP leave', async () => {
  const steps = [];
  const token = createJwtWithExp(Math.floor(Date.now() / 1000) + 3600);
  const harness = createFakeStompHarness();
  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory
  });

  ws.connect('cc-exit1', { id: 5, fullName: 'Cara' }, {
    onChatMessage: () => {},
    onCodeSync: () => {},
    onCursorMove: () => {},
    onPresenceUpdate: () => {}
  });
  harness.configs[0].onConnect();
  const client = harness.clients[0];

  const dedupMap = new Map([['CC-EXIT1', Promise.resolve()]]);

  const exitOk = await exitRoomSession({
    roomCode: 'cc-exit1',
    user: { id: 5, fullName: 'Cara' },
    webrtcLeave: () => steps.push('webrtcLeave'),
    wsDisconnect: (code, user) => {
      steps.push(`wsDisconnect:${code}`);
      ws.disconnect(code, user);
    },
    leaveRoomApi: async (code) => {
      steps.push(`httpLeave:${code}`);
    },
    joinDedupMap: dedupMap
  });

  assert.equal(exitOk.left, true);
  assert.equal(exitOk.httpLeaveCompleted, true);
  assert.deepEqual(steps, ['webrtcLeave', 'wsDisconnect:CC-EXIT1', 'httpLeave:CC-EXIT1']);
  assert.equal(dedupMap.has('CC-EXIT1'), false);
  assert.equal(client.deactivated, true);
  assert.equal(ws.isConnected(), false);
  assert.ok(client.subscriptions.every((s) => s.unsubscribed));
  assert.ok(
    client.published.some((p) => p.destination === '/app/room/CC-EXIT1/leave')
  );

  // Failed HTTP leave (403 non-transient) surfaces failure instead of silently reporting left: true
  const exitFailed = await exitRoomSession({
    roomCode: 'CC-EXIT1',
    user: { id: 5 },
    webrtcLeave: () => {},
    wsDisconnect: () => {},
    leaveRoomApi: async () => {
      throw Object.assign(new Error('Forbidden'), { response: { status: 403 } });
    }
  });
  assert.equal(exitFailed.left, false);
  assert.equal(exitFailed.httpLeaveCompleted, false);
  assert.ok(exitFailed.error);
});

test('7. Canonical uppercase room-code normalization applies across roomService, callService, and STOMP destinations', async () => {
  assert.equal(normalizeRoomCode(' cc-6rv69m '), 'CC-6RV69M');
  assert.equal(isValidRoomCode('cc-6rv69m'), true);
  assert.equal(isValidRoomCode('bad/room'), false);

  const requests = [];
  const fakeHttp = {
    async post(url, body) {
      requests.push({ method: 'POST', url, body });
      return { data: { success: true, data: { roomCode: 'CC-6RV69M' } } };
    },
    async get(url) {
      requests.push({ method: 'GET', url });
      return { data: url.includes('/call/') ? [] : { success: true } };
    },
    async delete(url) {
      requests.push({ method: 'DELETE', url });
      return { data: { success: true } };
    }
  };

  const rooms = createRoomService(fakeHttp);
  const calls = createCallService(fakeHttp);

  await rooms.getRoom(' cc-6rv69m ');
  await rooms.joinRoom('cc-6rv69m');
  await rooms.leaveRoom('cc-6rv69m');
  await rooms.closeRoom('cc-6rv69m');
  await calls.getCallParticipants(' cc-6rv69m ');

  assert.deepEqual(
    requests.map((r) => `${r.method} ${r.url}`),
    [
      'GET /rooms/CC-6RV69M',
      'POST /rooms/CC-6RV69M/join',
      'POST /rooms/CC-6RV69M/leave',
      'DELETE /rooms/CC-6RV69M',
      'GET /rooms/CC-6RV69M/call/participants'
    ]
  );

  const token = createJwtWithExp(Math.floor(Date.now() / 1000) + 3600);
  const harness = createFakeStompHarness();
  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory
  });

  ws.connect(' cc-6rv69m ', { id: 9, fullName: 'Dev' }, {
    onChatMessage: () => {},
    onCodeSync: () => {},
    onCursorMove: () => {},
    onPresenceUpdate: () => {}
  });
  harness.configs[0].onConnect();
  ws.sendChatMessage('cc-6rv69m', { id: 9, fullName: 'Dev' }, 'hi');
  ws.sendCallSignal('cc-6rv69m', { type: 'OFFER', sdp: {} });

  const subDests = harness.clients[0].subscriptions.map((s) => s.destination);
  assert.deepEqual(subDests, [
    '/topic/room/CC-6RV69M/chat',
    '/topic/room/CC-6RV69M/code',
    '/topic/room/CC-6RV69M/cursor',
    '/topic/room/CC-6RV69M/presence',
    '/topic/room/CC-6RV69M/call',
    '/user/queue/room/CC-6RV69M/call'
  ]);
  assert.equal(harness.clients[0].published[0].destination, '/app/room/CC-6RV69M/join');
  assert.equal(harness.clients[0].published[1].destination, '/app/room/CC-6RV69M/chat');
  assert.equal(harness.clients[0].published[2].destination, '/app/room/CC-6RV69M/call/signal');
  assert.equal(JSON.parse(harness.clients[0].published[2].body).roomCode, 'CC-6RV69M');
});

test('8. WebRTC CALL_PRESENCE array parsing and consistent targetId/receiverId handling', async () => {
  const peerArray = [{ userId: 2, username: 'Bob' }, { userId: 3, username: 'Eve' }];
  assert.deepEqual(parseCallPresencePayload(peerArray), peerArray);
  assert.deepEqual(parseCallPresencePayload(JSON.stringify(peerArray)), peerArray);
  assert.deepEqual(parseCallPresencePayload(null), []);
  assert.deepEqual(parseCallPresencePayload(''), []);
  assert.deepEqual(parseCallPresencePayload({ invalid: true }), []);

  assert.equal(resolveSignalTargetId({ targetId: 12 }), '12');
  assert.equal(resolveSignalTargetId({ receiverId: 15 }), '15');
  assert.equal(resolveSignalTargetId({ targetId: 22, receiverId: 99 }), '22');
  assert.equal(resolveSignalTargetId({}), null);

  assert.deepEqual(buildDirectedSignalTarget('44'), { targetId: 44, receiverId: 44 });
  assert.deepEqual(buildDirectedSignalTarget('peer-uuid'), { receiverId: 'peer-uuid' });

  // callService skips invalid room codes without hitting HTTP
  let httpCalled = false;
  const calls = createCallService({
    async get() {
      httpCalled = true;
      return { data: [] };
    }
  });
  assert.deepEqual(await calls.getCallParticipants('bad/room'), []);
  assert.equal(httpCalled, false);
});

test('9. Reconnection refreshes token in beforeConnect, re-verifies membership, and stops loops on auth/membership errors', async () => {
  const validExp = Math.floor(Date.now() / 1000) + 3600;
  let currentToken = createJwtWithExp(validExp);
  const harness = createFakeStompHarness();
  const membershipChecks = [];
  const authErrors = [];
  const membershipErrors = [];

  const ws = new WebSocketService({
    tokenProvider: () => currentToken,
    clientFactory: harness.clientFactory
  });

  ws.connect('CC-RECON1', { id: 3, fullName: 'Dana' }, {
    ensureMembership: async (code) => {
      membershipChecks.push(code);
    },
    onAuthError: (m) => authErrors.push(m),
    onMembershipError: (m) => membershipErrors.push(m)
  });

  // Initial connect succeeds
  harness.configs[0].onConnect();

  // Token rotates before reconnect -> beforeConnect must pick up new token & verify membership
  currentToken = createJwtWithExp(validExp + 600);
  await harness.configs[0].beforeConnect(harness.clients[0]);
  assert.equal(harness.clients[0].connectHeaders.Authorization, `Bearer ${currentToken}`);
  assert.deepEqual(membershipChecks, ['CC-RECON1']);

  // Forbidden STOMP ERROR frame terminates reconnect loop
  harness.configs[0].onStompError({ headers: { message: 'Forbidden: Room membership is not active' } });
  assert.equal(harness.clients[0].reconnectDelay, 0);
  assert.equal(harness.clients[0].deactivated, true);
  assert.equal(membershipErrors.length, 1);

  // Repeated pre-connect WebSocket close triggers onTransportError (NOT onAuthError) and stops reconnect loop
  const harness2 = createFakeStompHarness();
  const authErrors2 = [];
  const transportErrors2 = [];
  const ws2 = new WebSocketService({
    tokenProvider: () => currentToken,
    clientFactory: harness2.clientFactory
  });
  ws2.connect('CC-RECON2', { id: 3, fullName: 'Dana' }, {
    onAuthError: (m) => authErrors2.push(m),
    onTransportError: (m) => transportErrors2.push(m)
  });
  harness2.configs[0].onWebSocketClose();
  harness2.configs[0].onWebSocketClose();
  assert.equal(harness2.clients[0].reconnectDelay, 0);
  assert.equal(harness2.clients[0].deactivated, true);
  assert.equal(transportErrors2.length, 1);
  assert.equal(authErrors2.length, 0);
});

test('10. Reconnect and disconnect clear prior subscriptions cleanly without duplicate handlers', () => {
  const token = createJwtWithExp(Math.floor(Date.now() / 1000) + 3600);
  const harness = createFakeStompHarness();
  const callSignals = [];

  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory
  });
  ws.addCallSignalListener((payload) => callSignals.push(payload));

  ws.connect('CC-SUBS1', { id: 8, fullName: 'Eli' }, {
    onChatMessage: () => {},
    onCodeSync: () => {}
  });

  // First connect creates 4 subscriptions (chat, code, call, user call queue)
  harness.configs[0].onConnect();
  assert.equal(harness.clients[0].subscriptions.length, 4);
  const firstBatch = [...harness.clients[0].subscriptions];

  // Simulate reconnect onConnect firing again on same client
  harness.configs[0].onConnect();
  assert.equal(harness.clients[0].subscriptions.length, 8);
  assert.ok(firstBatch.every((s) => s.unsubscribed), 'Previous subscriptions must be unsubscribed before re-subscribing');

  const secondBatch = harness.clients[0].subscriptions.slice(4);
  assert.ok(secondBatch.every((s) => !s.unsubscribed));

  // Verify call signal listener fires once per message
  const callSub = secondBatch.find((s) => s.destination === '/topic/room/CC-SUBS1/call');
  callSub.handler({ body: JSON.stringify({ type: 'CALL_PRESENCE', payload: [{ userId: 2 }] }) });
  assert.equal(callSignals.length, 1);

  ws.disconnect('CC-SUBS1', { id: 8, fullName: 'Eli' });
  assert.ok(secondBatch.every((s) => s.unsubscribed));
  assert.equal(ws.subscriptions.size, 0);
});

test('11. Auth failure redirect clears session before /login navigation and deduplicates repeated callbacks', async () => {
  const events = [];
  const authRedirectedRef = { current: false };

  const ranFirst = performAuthErrorRedirect({
    authRedirectedRef,
    isInCall: true,
    leaveCall: () => events.push('leaveCall'),
    clearState: () => events.push('clearState'),
    logout: () => events.push('logout'),
    navigate: (path, opts) => events.push(`navigate:${path}:${opts?.replace}`)
  });
  const ranSecond = performAuthErrorRedirect({
    authRedirectedRef,
    isInCall: false,
    leaveCall: () => events.push('leaveCall2'),
    clearState: () => events.push('clearState2'),
    logout: () => events.push('logout2'),
    navigate: (path) => events.push(`navigate2:${path}`)
  });

  assert.equal(ranFirst, true);
  assert.equal(ranSecond, false);
  assert.deepEqual(events, ['clearState', 'leaveCall', 'logout', 'navigate:/login:true']);

  // Token expiring prior to beforeConnect invokes onAuthError cleanly without throwing rejection
  let token = createJwtWithExp(Math.floor(Date.now() / 1000) + 3600);
  const harness = createFakeStompHarness();
  const authErrors = [];
  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory
  });
  ws.connect('CC-EXP1', { id: 1, fullName: 'Fay' }, {
    onAuthError: (msg) => authErrors.push(msg)
  });

  token = createJwtWithExp(Math.floor(Date.now() / 1000) - 10);
  await harness.configs[0].beforeConnect(harness.clients[0]);
  assert.equal(authErrors.length, 1);
  assert.equal(harness.clients[0].reconnectDelay, 0);
  assert.equal(harness.clients[0].deactivated, true);
});

test('12. Reconnect uses read-only verifyMembership and preserves reconnect loop on transient network outage', async () => {
  const requests = [];
  const fakeHttp = {
    async get(url) {
      requests.push(`GET ${url}`);
      return { data: [] };
    },
    async post(url) {
      requests.push(`POST ${url}`);
      return { data: { success: true } };
    }
  };
  const roomApi = createRoomService(fakeHttp);
  assert.equal(await roomApi.verifyMembership(' cc-mem1 '), true);
  assert.deepEqual(requests, ['GET /rooms/CC-MEM1/call/participants']);

  const token = createJwtWithExp(Math.floor(Date.now() / 1000) + 3600);
  const harness = createFakeStompHarness();
  const authErrors = [];
  const membershipErrors = [];
  const waitingEvents = [];
  let mode = 'network';

  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory
  });
  ws.connect('CC-MEM1', { id: 2, fullName: 'Gus' }, {
    ensureMembership: async () => {
      if (mode === 'network') {
        throw Object.assign(new Error('Network Error'), { code: 'ERR_NETWORK' });
      }
      if (mode === 'forbidden') {
        throw Object.assign(new Error('Forbidden'), { response: { status: 403 } });
      }
    },
    onAuthError: (m) => authErrors.push(m),
    onMembershipError: (m) => membershipErrors.push(m),
    onReconnectWaiting: (e) => waitingEvents.push(e)
  });
  harness.configs[0].onConnect();

  // Transient network failure must NOT evict user or stop reconnecting
  await harness.configs[0].beforeConnect(harness.clients[0]);
  assert.equal(waitingEvents.length, 1);
  assert.equal(membershipErrors.length, 0);
  assert.equal(authErrors.length, 0);
  assert.equal(harness.clients[0].deactivated, false);
  assert.equal(harness.clients[0].reconnectDelay, 4000);

  // Explicit 403 Forbidden stops reconnect cleanly and notifies membership revocation
  mode = 'forbidden';
  await harness.configs[0].beforeConnect(harness.clients[0]);
  assert.equal(membershipErrors.length, 1);
  assert.equal(harness.clients[0].deactivated, true);
  assert.equal(harness.clients[0].reconnectDelay, 0);
});

test('13. exitRoomSession retries transient leave failures, exposes persistent failures, and keepalive uses Bearer fetch', async () => {
  let transientAttempts = 0;
  const dedup1 = new Map([['CC-TRY1', Promise.resolve()]]);
  const resRetrySuccess = await exitRoomSession({
    roomCode: 'cc-try1',
    user: { id: 7 },
    webrtcLeave: () => {},
    wsDisconnect: () => {},
    leaveRoomApi: async () => {
      transientAttempts += 1;
      if (transientAttempts === 1) {
        throw Object.assign(new Error('Network Error'), { code: 'ERR_NETWORK' });
      }
    },
    joinDedupMap: dedup1
  });
  assert.equal(transientAttempts, 2);
  assert.equal(resRetrySuccess.left, true);
  assert.equal(resRetrySuccess.httpLeaveCompleted, true);
  assert.equal(dedup1.has('CC-TRY1'), false);

  let exhaustedAttempts = 0;
  const resExhausted = await exitRoomSession({
    roomCode: 'CC-FAIL1',
    user: { id: 7 },
    leaveRoomApi: async () => {
      exhaustedAttempts += 1;
      throw Object.assign(new Error('Network Error'), { code: 'ERR_NETWORK' });
    }
  });
  assert.equal(exhaustedAttempts, 2);
  assert.equal(resExhausted.left, false);
  assert.equal(resExhausted.httpLeaveCompleted, false);

  // 404 on leave means room already removed on server
  const res404 = await exitRoomSession({
    roomCode: 'CC-GONE1',
    user: { id: 7 },
    leaveRoomApi: async () => {
      throw Object.assign(new Error('Not Found'), { response: { status: 404 } });
    }
  });
  assert.equal(res404.left, true);

  // Verify leaveRoomKeepalive sets keepalive: true + Authorization header
  const fetchCalls = [];
  const origFetch = globalThis.fetch;
  globalThis.fetch = async (url, init) => {
    fetchCalls.push({ url, init });
    return { ok: true };
  };
  try {
    const rooms = createRoomService({});
    const ok = rooms.leaveRoomKeepalive(' cc-keep1 ', () => 'jwt-abc');
    assert.equal(ok, true);
    assert.equal(fetchCalls.length, 1);
    assert.equal(fetchCalls[0].url, '/api/rooms/CC-KEEP1/leave');
    assert.equal(fetchCalls[0].init.method, 'POST');
    assert.equal(fetchCalls[0].init.keepalive, true);
    assert.equal(fetchCalls[0].init.headers.Authorization, 'Bearer jwt-abc');
  } finally {
    globalThis.fetch = origFetch;
  }
});

test('14. Malformed JWT exp values fail safely and stale connectionSeq callbacks cannot mutate newer connections', async () => {
  const makeRawJwt = (payloadObj) => {
    const h = Buffer.from(JSON.stringify({ alg: 'HS256' })).toString('base64url');
    const p = Buffer.from(JSON.stringify(payloadObj)).toString('base64url');
    return `${h}.${p}.sig`;
  };

  assert.equal(decodeJwtExpirationMs('not-a-jwt'), null);
  assert.equal(decodeJwtExpirationMs('a.!!!.c'), null);
  assert.equal(decodeJwtExpirationMs(makeRawJwt({ sub: 'alice' })), null);
  assert.equal(decodeJwtExpirationMs(makeRawJwt({ exp: '9999999999' })), null);
  assert.equal(decodeJwtExpirationMs(makeRawJwt({ exp: Number.POSITIVE_INFINITY })), null);
  assert.equal(isJwtExpired(makeRawJwt({ exp: 'bad' })), true);
  assert.equal(isJwtExpired(makeRawJwt({ sub: 'alice' })), true);

  const token = createJwtWithExp(Math.floor(Date.now() / 1000) + 3600);
  const harness = createFakeStompHarness();
  const ws = new WebSocketService({
    tokenProvider: () => token,
    clientFactory: harness.clientFactory
  });

  const conn1Errors = [];
  ws.connect('CC-SEQ1', { id: 1, fullName: 'One' }, { onError: (e) => conn1Errors.push(e) });
  // Disconnect advances connectionSeq, invalidating client[0]'s callbacks
  ws.disconnect('CC-SEQ1', { id: 1, fullName: 'One' });

  ws.connect('CC-SEQ2', { id: 1, fullName: 'One' }, {});
  harness.configs[1].onConnect();

  // Firing old client[0] callbacks must NOT corrupt active client[1] state
  harness.configs[0].onWebSocketClose();
  harness.configs[0].onStompError({ headers: { message: 'Forbidden: stale' } });
  await harness.configs[0].beforeConnect(harness.clients[0]);

  assert.equal(ws.isConnected(), true);
  assert.equal(ws.currentRoomCode, 'CC-SEQ2');
  assert.equal(conn1Errors.length, 0);
});

test('15. roomService.getRoomProject and getRoomFiles normalize codes and reject invalid codes', async () => {
  const requests = [];
  const roomApi = createRoomService({
    async get(url) {
      requests.push(url);
      return { data: { success: true, data: url.endsWith('/files') ? [] : { id: 20 } } };
    }
  });

  const proj = await roomApi.getRoomProject(' cc-6rv69m ');
  const files = await roomApi.getRoomFiles(' cc-6rv69m ');

  assert.equal(proj.data.id, 20);
  assert.deepEqual(files.data, []);
  assert.deepEqual(requests, ['/rooms/CC-6RV69M/project', '/rooms/CC-6RV69M/files']);

  await assert.rejects(() => roomApi.getRoomProject('invalid/code'), /Invalid collaboration room code/);
  await assert.rejects(() => roomApi.getRoomFiles('invalid/code'), /Invalid collaboration room code/);
});

test('16. loadWorkspaceData loads guest and owner workspaces via room-scoped endpoints and cleans up on failure', async () => {
  const calls = [];
  const guestRoomApi = {
    async joinRoom(code) {
      calls.push(`join:${code}`);
      return { success: true, data: { roomCode: code, projectId: 999 } };
    },
    async getRoomProject(code) {
      calls.push(`roomProject:${code}`);
      return { success: true, data: { id: 20, name: 'Algo Project' } };
    },
    async getRoomFiles(code) {
      calls.push(`roomFiles:${code}`);
      return { success: true, data: [{ id: 1, fileName: 'Main.java' }] };
    },
    async leaveRoom(code) {
      calls.push(`leave:${code}`);
    }
  };
  const unusedDirectApi = {
    async getProject() {
      throw new Error('Guest must not call direct /projects/{id}');
    },
    async getProjectFiles() {
      throw new Error('Guest must not call direct /projects/{id}/files');
    }
  };

  const guestWorkspace = await loadWorkspaceData({
    paramRoomCode: ' cc-abc123 ',
    roomApi: guestRoomApi,
    projectApi: unusedDirectApi,
    fileApi: unusedDirectApi,
    joinDedupMap: new Map()
  });
  assert.equal(guestWorkspace.joinedRoomCode, 'CC-ABC123');
  assert.equal(guestWorkspace.project.id, 20);
  assert.equal(guestWorkspace.files.length, 1);
  assert.deepEqual(calls, ['join:CC-ABC123', 'roomProject:CC-ABC123', 'roomFiles:CC-ABC123']);

  // Failed room-scoped read cleans up membership via leaveRoom
  const failCalls = [];
  const dedupFail = new Map();
  await assert.rejects(
    () => loadWorkspaceData({
      paramRoomCode: 'cc-fail99',
      roomApi: {
        async joinRoom(code) {
          failCalls.push(`join:${code}`);
          return { success: true, data: { roomCode: code, projectId: 20 } };
        },
        async getRoomProject() {
          throw Object.assign(new Error('Forbidden'), { response: { status: 403 } });
        },
        async getRoomFiles() {
          return { success: true, data: [] };
        },
        async leaveRoom(code) {
          failCalls.push(`leave:${code}`);
        }
      },
      projectApi: unusedDirectApi,
      fileApi: unusedDirectApi,
      joinDedupMap: dedupFail
    }),
    /Forbidden/
  );
  assert.deepEqual(failCalls, ['join:CC-FAIL99', 'leave:CC-FAIL99']);
  assert.equal(dedupFail.has('CC-FAIL99'), false);

  // Owner path uses createOrGetRoom -> joinRoom -> roomProject/roomFiles without falling back to /projects
  const ownerCalls = [];
  const ownerWorkspace = await loadWorkspaceData({
    projectId: 20,
    roomApi: {
      async createOrGetRoom(id) {
        ownerCalls.push(`create:${id}`);
        return { success: true, data: { roomCode: 'CC-OWN1' } };
      },
      async joinRoom(code) {
        ownerCalls.push(`join:${code}`);
        return { success: true, data: { roomCode: code, projectId: 20 } };
      },
      async getRoomProject(code) {
        ownerCalls.push(`roomProject:${code}`);
        return { success: true, data: { id: 20, name: 'Owner Proj' } };
      },
      async getRoomFiles(code) {
        ownerCalls.push(`roomFiles:${code}`);
        return { success: true, data: [{ id: 5, fileName: 'App.py' }] };
      }
    },
    projectApi: unusedDirectApi,
    fileApi: unusedDirectApi,
    joinDedupMap: new Map()
  });
  assert.equal(ownerWorkspace.joinedRoomCode, 'CC-OWN1');
  assert.equal(ownerWorkspace.files[0].fileName, 'App.py');
  assert.deepEqual(ownerCalls, ['create:20', 'join:CC-OWN1', 'roomProject:CC-OWN1', 'roomFiles:CC-OWN1']);
});
