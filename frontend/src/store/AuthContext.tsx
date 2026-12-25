import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { api, getStoredToken, setStoredToken } from '../api/client';
import type { User } from '../types/contract';

const USER_STORAGE_KEY = 'krikbuzz.user';

interface AuthContextValue {
  user: User | null;
  token: string | null;
  loading: boolean;
  login: (email: string, password: string) => Promise<User>;
  signup: (email: string, password: string, name: string) => Promise<User>;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function readStoredUser(): User | null {
  try {
    const raw = window.localStorage.getItem(USER_STORAGE_KEY);
    return raw ? (JSON.parse(raw) as User) : null;
  } catch {
    return null;
  }
}

function writeStoredUser(user: User | null): void {
  try {
    if (user) {
      window.localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(user));
    } else {
      window.localStorage.removeItem(USER_STORAGE_KEY);
    }
  } catch {
    // ignore storage errors
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => getStoredToken());
  const [user, setUser] = useState<User | null>(() => (getStoredToken() ? readStoredUser() : null));
  const [loading, setLoading] = useState<boolean>(() => Boolean(getStoredToken()));

  // Validate stored token silently on mount; public WS feed is never interrupted.
  useEffect(() => {
    const existing = getStoredToken();
    if (!existing) {
      setLoading(false);
      return;
    }
    let active = true;
    api
      .me()
      .then((fresh) => {
        if (!active) return;
        setUser(fresh);
        writeStoredUser(fresh);
      })
      .catch(() => {
        if (!active) return;
        setStoredToken(null);
        writeStoredUser(null);
        setToken(null);
        setUser(null);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const persistSession = useCallback((nextToken: string, nextUser: User) => {
    setStoredToken(nextToken);
    writeStoredUser(nextUser);
    setToken(nextToken);
    setUser(nextUser);
  }, []);

  const login = useCallback(
    async (email: string, password: string) => {
      const res = await api.login(email, password);
      persistSession(res.token, res.user);
      return res.user;
    },
    [persistSession],
  );

  const signup = useCallback(
    async (email: string, password: string, name: string) => {
      const res = await api.signup(email, password, name);
      persistSession(res.token, res.user);
      return res.user;
    },
    [persistSession],
  );

  const logout = useCallback(() => {
    setStoredToken(null);
    writeStoredUser(null);
    setToken(null);
    setUser(null);
  }, []);

  return (
    <AuthContext.Provider value={{ user, token, loading, login, signup, logout }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
