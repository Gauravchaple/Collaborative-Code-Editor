const MAX_SAFE_TIMEOUT_MS = 2_147_483_647;

/**
 * Decodes the JWT `exp` claim in milliseconds using base64url decoding.
 * Returns null if the token is missing, malformed, or lacks a positive numeric `exp`.
 */
export function decodeJwtExpirationMs(token) {
  if (typeof token !== 'string') {
    return null;
  }
  const trimmed = token.trim();
  const parts = trimmed.split('.');
  if (parts.length !== 3 || parts.some((part) => !part)) {
    return null;
  }
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=');
    const json = typeof atob === 'function'
      ? atob(padded)
      : Buffer.from(padded, 'base64').toString('utf8');
    const payload = JSON.parse(json);
    if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
      return null;
    }
    return typeof payload.exp === 'number' && Number.isFinite(payload.exp) && payload.exp > 0
      ? payload.exp * 1000
      : null;
  } catch {
    return null;
  }
}

/**
 * Returns true if the JWT is missing, malformed, lacks a valid numeric `exp`,
 * or has passed its expiration timestamp.
 */
export function isJwtExpired(token, nowMs = Date.now()) {
  const expMs = decodeJwtExpirationMs(token);
  return expMs === null || nowMs >= expMs;
}

/**
 * Computes a clamped delay in milliseconds until token expiration, or 0 if invalid/expired.
 */
export function getJwtRemainingMs(token, nowMs = Date.now()) {
  const expMs = decodeJwtExpirationMs(token);
  if (expMs === null || nowMs >= expMs) {
    return 0;
  }
  return Math.min(expMs - nowMs, MAX_SAFE_TIMEOUT_MS);
}

/**
 * Strips authentication secrets (`token`, `tokenType`, `password`, etc.) before
 * storing profile metadata in `localStorage` so the JWT exists in one place (`token`).
 */
export function sanitizeUserForStorage(rawUser) {
  if (!rawUser || typeof rawUser !== 'object' || Array.isArray(rawUser)) {
    return null;
  }
  const {
    token: _token,
    tokenType: _tokenType,
    accessToken: _accessToken,
    refreshToken: _refreshToken,
    password: _password,
    ...safeProfile
  } = rawUser;

  if (safeProfile.id == null && safeProfile.userId != null) {
    safeProfile.id = safeProfile.userId;
  }
  if (safeProfile.userId == null && safeProfile.id != null) {
    safeProfile.userId = safeProfile.id;
  }
  return safeProfile;
}

export function getStoredToken(storage = globalThis.localStorage) {
  try {
    const raw = storage?.getItem?.('token');
    if (typeof raw !== 'string') {
      return null;
    }
    const trimmed = raw.trim();
    return trimmed || null;
  } catch {
    return null;
  }
}

export function getValidStoredToken(storage = globalThis.localStorage, nowMs = Date.now()) {
  const token = getStoredToken(storage);
  if (!token || isJwtExpired(token, nowMs)) {
    return null;
  }
  return token;
}

/**
 * Safely reads persisted user profile JSON without crashing on corrupted storage.
 * Strips legacy duplicated token fields if encountered.
 */
export function readPersistedUser(storage = globalThis.localStorage) {
  try {
    const raw = storage?.getItem?.('user');
    if (!raw || typeof raw !== 'string') {
      return null;
    }
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      storage?.removeItem?.('user');
      return null;
    }
    const hadSensitiveFields =
      'token' in parsed || 'tokenType' in parsed || 'accessToken' in parsed || 'refreshToken' in parsed;
    const sanitized = sanitizeUserForStorage(parsed);
    if (hadSensitiveFields && sanitized) {
      storage?.setItem?.('user', JSON.stringify(sanitized));
    }
    return sanitized;
  } catch {
    try {
      storage?.removeItem?.('user');
    } catch {
      // Ignore storage cleanup error
    }
    return null;
  }
}

export function persistAuthSession(authData, storage = globalThis.localStorage) {
  if (!authData || typeof authData !== 'object' || typeof authData.token !== 'string' || !authData.token.trim()) {
    throw new Error('Invalid authentication response: missing token');
  }
  const cleanToken = authData.token.trim();
  const safeUser = sanitizeUserForStorage(authData);
  try {
    storage?.setItem?.('token', cleanToken);
    if (safeUser) {
      storage?.setItem?.('user', JSON.stringify(safeUser));
    }
  } catch {
    // Ignore storage write error in restricted environments
  }
  return { token: cleanToken, user: safeUser };
}

export function clearAuthSession(storage = globalThis.localStorage) {
  try {
    storage?.removeItem?.('token');
    storage?.removeItem?.('user');
  } catch {
    // Ignore storage removal error
  }
}

/**
 * Distinguishes rejected credentials (401/403) from transient network/5xx errors
 * during session bootstrap so temporary backend outages do not force-logout valid sessions.
 */
export function classifyAuthInitError(err) {
  const status = err?.response?.status;
  if (status === 401 || status === 403) {
    return { shouldLogout: true, isTransient: false };
  }
  return { shouldLogout: false, isTransient: true };
}

export function isAuthRoutePath(pathname = '') {
  if (typeof pathname !== 'string') {
    return false;
  }
  return pathname === '/' || pathname.startsWith('/login') || pathname.startsWith('/register');
}

/**
 * Coordinates 401 response handling without triggering redirect loops on login/register
 * endpoints or auth pages.
 */
export function evaluateUnauthorizedHttpResponse({
  status,
  requestUrl = '',
  currentPathname = '',
  alreadyRedirecting = false
}) {
  if (status !== 401) {
    return { shouldClearSession: false, shouldRedirect: false };
  }

  const normalizedUrl = String(requestUrl).toLowerCase();
  if (normalizedUrl.includes('/auth/login') || normalizedUrl.includes('/auth/register')) {
    return { shouldClearSession: false, shouldRedirect: false };
  }

  if (alreadyRedirecting || isAuthRoutePath(currentPathname)) {
    return { shouldClearSession: true, shouldRedirect: false };
  }

  return { shouldClearSession: true, shouldRedirect: true };
}

/**
 * Navigates to /login using History API SPA replacement (never hard-reloading the page).
 */
export function navigateToLoginWithoutReload(windowObj = globalThis.window) {
  const pathname = windowObj?.location?.pathname || '';
  if (isAuthRoutePath(pathname)) {
    return false;
  }
  if (typeof windowObj?.history?.replaceState === 'function') {
    windowObj.history.replaceState({}, '', '/login');
    if (typeof windowObj.dispatchEvent === 'function' && typeof PopStateEvent === 'function') {
      windowObj.dispatchEvent(new PopStateEvent('popstate'));
    }
    return true;
  }
  return false;
}
