import React, { createContext, useContext, useState, useEffect, useCallback } from 'react';
import { authService } from '../services/authService';
import { registerUnauthorizedHandler, resetUnauthorizedRedirectState } from '../services/api';
import { formatSafeAuthErrorDetail } from '../utils/roomLifecycle';
import {
  classifyAuthInitError,
  clearAuthSession,
  getJwtRemainingMs,
  getStoredToken,
  isJwtExpired,
  persistAuthSession,
  readPersistedUser,
  sanitizeUserForStorage
} from '../utils/authSession';

const AuthContext = createContext(null);

export const AuthProvider = ({ children }) => {
  const [token, setToken] = useState(() => {
    const stored = getStoredToken();
    if (!stored || isJwtExpired(stored)) {
      return null;
    }
    return stored;
  });
  const [user, setUser] = useState(() => {
    const stored = getStoredToken();
    if (!stored || isJwtExpired(stored)) {
      return null;
    }
    return readPersistedUser();
  });
  const [loading, setLoading] = useState(true);

  const logout = useCallback(() => {
    setToken(null);
    setUser(null);
    clearAuthSession();
  }, []);

  useEffect(() => {
    return registerUnauthorizedHandler(() => {
      logout();
    });
  }, [logout]);

  useEffect(() => {
    let isMounted = true;

    const initAuth = async () => {
      const storedToken = getStoredToken();
      if (!storedToken) {
        clearAuthSession();
        if (isMounted) {
          setToken(null);
          setUser(null);
          setLoading(false);
        }
        return;
      }

      if (isJwtExpired(storedToken)) {
        if (isMounted) {
          logout();
          setLoading(false);
        } else {
          clearAuthSession();
        }
        return;
      }

      try {
        const profile = await authService.getCurrentUser();
        if (isMounted && profile && profile.success && profile.data) {
          const safeProfile = sanitizeUserForStorage(profile.data);
          setUser(safeProfile);
          if (safeProfile) {
            localStorage.setItem('user', JSON.stringify(safeProfile));
          }
        }
      } catch (err) {
        console.error('Session verification failed:', formatSafeAuthErrorDetail(err));
        const decision = classifyAuthInitError(err);
        if (decision.shouldLogout) {
          if (isMounted) {
            logout();
          } else {
            clearAuthSession();
          }
        }
      } finally {
        if (isMounted) {
          setLoading(false);
        }
      }
    };

    initAuth();
    return () => {
      isMounted = false;
    };
  }, [logout]);

  useEffect(() => {
    if (!token) {
      return undefined;
    }
    const remainingMs = getJwtRemainingMs(token);
    if (remainingMs <= 0) {
      logout();
      return undefined;
    }
    const timer = setTimeout(() => {
      logout();
    }, remainingMs);
    return () => clearTimeout(timer);
  }, [token, logout]);

  const login = async (email, password) => {
    const res = await authService.login(email, password);
    if (res.success && res.data) {
      resetUnauthorizedRedirectState();
      const session = persistAuthSession(res.data);
      setToken(session.token);
      setUser(session.user);
      return session.user;
    }
    throw new Error(res.message || 'Login failed');
  };

  const register = async (fullName, email, password, confirmPassword) => {
    const res = await authService.register(fullName, email, password, confirmPassword);
    if (res.success && res.data) {
      resetUnauthorizedRedirectState();
      const session = persistAuthSession(res.data);
      setToken(session.token);
      setUser(session.user);
      return session.user;
    }
    throw new Error(res.message || 'Registration failed');
  };

  const isAuthenticated = Boolean(token && !isJwtExpired(token));

  return (
    <AuthContext.Provider
      value={{
        user,
        token,
        isAuthenticated,
        loading,
        login,
        register,
        logout
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
