import axios from 'axios';
import {
  clearAuthSession,
  evaluateUnauthorizedHttpResponse,
  getStoredToken,
  isJwtExpired,
  navigateToLoginWithoutReload
} from '../utils/authSession.js';

const API_BASE_URL = import.meta.env?.VITE_API_BASE_URL || '/api';

let unauthorizedHandler = null;
let isRedirectingToLogin = false;

export function registerUnauthorizedHandler(handler) {
  unauthorizedHandler = typeof handler === 'function' ? handler : null;
  isRedirectingToLogin = false;
  return () => {
    if (unauthorizedHandler === handler) {
      unauthorizedHandler = null;
    }
  };
}

export function resetUnauthorizedRedirectState() {
  isRedirectingToLogin = false;
}

const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json'
  }
});

// Attach valid, unexpired JWT token to authenticated endpoints
api.interceptors.request.use(
  (config) => {
    const requestUrl = String(config?.url || '').toLowerCase();
    if (requestUrl.includes('/auth/login') || requestUrl.includes('/auth/register')) {
      return config;
    }

    const token = getStoredToken(globalThis.localStorage);
    if (token) {
      if (isJwtExpired(token)) {
        clearAuthSession(globalThis.localStorage);
        unauthorizedHandler?.();
      } else {
        config.headers = config.headers || {};
        config.headers.Authorization = `Bearer ${token}`;
      }
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// Intercept 401 responses without triggering redirect loops
api.interceptors.response.use(
  (response) => response,
  (error) => {
    const status = error?.response?.status;
    const currentPathname = globalThis.window?.location?.pathname || '';
    const decision = evaluateUnauthorizedHttpResponse({
      status,
      requestUrl: error?.config?.url,
      currentPathname,
      alreadyRedirecting: isRedirectingToLogin
    });

    if (decision.shouldClearSession) {
      clearAuthSession(globalThis.localStorage);
      if (decision.shouldRedirect) {
        isRedirectingToLogin = true;
      }
      if (unauthorizedHandler) {
        unauthorizedHandler();
      } else if (decision.shouldRedirect) {
        navigateToLoginWithoutReload(globalThis.window);
      }
    }
    return Promise.reject(error);
  }
);

export default api;
