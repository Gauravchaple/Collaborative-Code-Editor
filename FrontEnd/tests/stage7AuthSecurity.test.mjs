import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  classifyAuthInitError,
  clearAuthSession,
  decodeJwtExpirationMs,
  evaluateUnauthorizedHttpResponse,
  getJwtRemainingMs,
  getStoredToken,
  getValidStoredToken,
  isJwtExpired,
  persistAuthSession,
  readPersistedUser,
  sanitizeUserForStorage
} from '../src/utils/authSession.js';
import { WebSocketService } from '../src/services/websocketService.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

function makeJwt(payload) {
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  return `${header}.${body}.sig`;
}

function createMemoryStorage(initial = {}) {
  const map = new Map(Object.entries(initial));
  return {
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
    removeItem: (key) => map.delete(key),
    dump: () => Object.fromEntries(map.entries())
  };
}

test('AUD-08: package-lock resolves patched websocket-driver and dompurify via safe overrides', () => {
  const lockPath = path.resolve(__dirname, '../package-lock.json');
  const pkgPath = path.resolve(__dirname, '../package.json');
  const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
  const lock = JSON.parse(fs.readFileSync(lockPath, 'utf8'));

  assert.equal(pkg.overrides['websocket-driver'], '^0.8.2');
  assert.equal(pkg.overrides.dompurify, '^3.5.1');

  const wsDriverVer = lock.packages['node_modules/websocket-driver']?.version;
  const dompurifyVer = lock.packages['node_modules/dompurify']?.version;
  assert.ok(wsDriverVer && !wsDriverVer.startsWith('0.7.'), `Expected patched websocket-driver, got ${wsDriverVer}`);
  assert.ok(dompurifyVer && dompurifyVer.startsWith('3.5.'), `Expected patched dompurify >= 3.5.0, got ${dompurifyVer}`);
});

test('AUD-09: JWT expiry treats valid exp as active and missing, malformed, or expired tokens as invalid', () => {
  const nowMs = 1_700_000_000_000;
  const validToken = makeJwt({ sub: 'alice@codecollab.io', exp: Math.floor(nowMs / 1000) + 600 });
  const expiredToken = makeJwt({ sub: 'alice@codecollab.io', exp: Math.floor(nowMs / 1000) - 10 });
  const missingExpToken = makeJwt({ sub: 'alice@codecollab.io' });
  const stringExpToken = makeJwt({ sub: 'alice@codecollab.io', exp: '9999999999' });
  const zeroExpToken = makeJwt({ sub: 'alice@codecollab.io', exp: 0 });
  const negativeExpToken = makeJwt({ sub: 'alice@codecollab.io', exp: -100 });
  const arrayPayloadToken = `${Buffer.from('{}').toString('base64url')}.${Buffer.from('[]').toString('base64url')}.sig`;

  assert.equal(isJwtExpired(validToken, nowMs), false);
  assert.equal(getJwtRemainingMs(validToken, nowMs), 600_000);
  assert.equal(decodeJwtExpirationMs(validToken), (Math.floor(nowMs / 1000) + 600) * 1000);

  for (const invalidToken of [
    null,
    undefined,
    '',
    '   ',
    'not-a-jwt',
    'a..c',
    'a.!!!.c',
    expiredToken,
    missingExpToken,
    stringExpToken,
    zeroExpToken,
    negativeExpToken,
    arrayPayloadToken
  ]) {
    assert.equal(isJwtExpired(invalidToken, nowMs), true, `Expected token to be treated as expired/invalid: ${String(invalidToken)}`);
    assert.equal(getJwtRemainingMs(invalidToken, nowMs), 0);
  }

  // WebSocketService rejects missing-exp tokens instead of activating STOMP reconnect loop
  const ws = new WebSocketService({
    tokenProvider: () => missingExpToken,
    nowProvider: () => nowMs
  });
  const authErrors = [];
  const started = ws.connect('CC-AUTH1', { id: 1 }, { onAuthError: (msg) => authErrors.push(msg) });
  assert.equal(started, false);
  assert.equal(authErrors.length, 1);
});

test('AUD-09: Persisted session avoids duplicated JWT inside user JSON and tolerates malformed storage', () => {
  const nowMs = Date.now();
  const validJwt = makeJwt({ sub: 'bob@codecollab.io', exp: Math.floor(nowMs / 1000) + 3600 });
  const storage = createMemoryStorage();

  const saved = persistAuthSession(
    {
      token: validJwt,
      tokenType: 'Bearer',
      userId: 7,
      email: 'bob@codecollab.io',
      fullName: 'Bob Dev',
      role: 'ROLE_USER'
    },
    storage
  );

  assert.equal(getStoredToken(storage), validJwt);
  assert.equal(getValidStoredToken(storage, nowMs), validJwt);

  const persistedUserRaw = storage.getItem('user');
  assert.ok(persistedUserRaw);
  assert.equal(persistedUserRaw.includes(validJwt), false, 'JWT must not be duplicated in user localStorage item');
  assert.equal('token' in saved.user, false);
  assert.equal('tokenType' in saved.user, false);
  assert.equal(saved.user.id, 7);
  assert.equal(saved.user.userId, 7);
  assert.equal(saved.user.email, 'bob@codecollab.io');

  // Legacy user entry containing duplicated token gets scrubbed on read
  storage.setItem('user', JSON.stringify({ userId: 7, email: 'bob@codecollab.io', token: validJwt, tokenType: 'Bearer' }));
  const migratedUser = readPersistedUser(storage);
  assert.equal(migratedUser.email, 'bob@codecollab.io');
  assert.equal('token' in migratedUser, false);
  assert.equal(storage.getItem('user').includes(validJwt), false);

  // Corrupted/malformed user JSON does not crash and cleans up corrupted key
  for (const corrupted of ['{broken-json', 'null', '["not-an-object"]', '42']) {
    storage.setItem('user', corrupted);
    assert.equal(readPersistedUser(storage), null);
    assert.equal(storage.getItem('user'), null);
  }

  // Logout cleanup removes both keys cleanly
  clearAuthSession(storage);
  assert.equal(storage.getItem('token'), null);
  assert.equal(storage.getItem('user'), null);

  // sanitizeUserForStorage rejects non-objects and strips sensitive fields
  assert.equal(sanitizeUserForStorage(null), null);
  assert.equal(sanitizeUserForStorage(['x']), null);
});

test('AUD-09: Transient initAuth errors do not force logout while 401/403 and protected-route 401 rules prevent redirect loops', () => {
  // Network outage and 5xx outages preserve valid non-expired local session
  assert.deepEqual(classifyAuthInitError(new Error('Network Error')), { shouldLogout: false, isTransient: true });
  assert.deepEqual(classifyAuthInitError({ response: { status: 503 } }), { shouldLogout: false, isTransient: true });
  assert.deepEqual(classifyAuthInitError({ response: { status: 500 } }), { shouldLogout: false, isTransient: true });

  // Rejected tokens log out cleanly
  assert.deepEqual(classifyAuthInitError({ response: { status: 401 } }), { shouldLogout: true, isTransient: false });
  assert.deepEqual(classifyAuthInitError({ response: { status: 403 } }), { shouldLogout: true, isTransient: false });

  // 401 from login/register failed credentials never clears active session or loops
  assert.deepEqual(
    evaluateUnauthorizedHttpResponse({ status: 401, requestUrl: '/auth/login', currentPathname: '/login', alreadyRedirecting: false }),
    { shouldClearSession: false, shouldRedirect: false }
  );
  assert.deepEqual(
    evaluateUnauthorizedHttpResponse({ status: 401, requestUrl: '/auth/register', currentPathname: '/register', alreadyRedirecting: false }),
    { shouldClearSession: false, shouldRedirect: false }
  );

  // 401 on protected routes triggers single clean clear + redirect
  assert.deepEqual(
    evaluateUnauthorizedHttpResponse({ status: 401, requestUrl: '/projects', currentPathname: '/dashboard', alreadyRedirecting: false }),
    { shouldClearSession: true, shouldRedirect: true }
  );
  assert.deepEqual(
    evaluateUnauthorizedHttpResponse({ status: 401, requestUrl: '/projects', currentPathname: '/dashboard', alreadyRedirecting: true }),
    { shouldClearSession: true, shouldRedirect: false }
  );

  // 401 while already on auth pages ('/', '/login', '/register') clears token without triggering reload loop
  assert.deepEqual(
    evaluateUnauthorizedHttpResponse({ status: 401, requestUrl: '/users/me', currentPathname: '/', alreadyRedirecting: false }),
    { shouldClearSession: true, shouldRedirect: false }
  );
  assert.deepEqual(
    evaluateUnauthorizedHttpResponse({ status: 401, requestUrl: '/users/me', currentPathname: '/login', alreadyRedirecting: false }),
    { shouldClearSession: true, shouldRedirect: false }
  );
});
