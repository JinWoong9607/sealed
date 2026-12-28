import {
  createContext,
  useCallback,
  useContext,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { configureApiAuth } from './api-client';

export interface AuthAccount {
  account: string;
  userId: number;
  role: 'SENDER' | 'RECIPIENT' | string;
  displayName: string;
}

export interface AuthSession {
  accessToken: string;
  account: AuthAccount;
}

interface AuthContextValue {
  session: AuthSession | null;
  authNotice: string | null;
  setSession: (session: AuthSession) => void;
  logout: () => void;
  clearAuthNotice: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

const UNAUTHORIZED_NOTICE = '세션이 만료되었거나 인증에 실패했습니다. 다시 로그인해 주세요.';

export function AuthProvider({ children }: { children: ReactNode }) {
  // Keep JWT strictly in React memory; never persist tokens to localStorage/sessionStorage.
  const [session, setSessionState] = useState<AuthSession | null>(null);
  const [authNotice, setAuthNotice] = useState<string | null>(null);
  const tokenRef = useRef<string | null>(null);

  const setSession = useCallback((next: AuthSession) => {
    tokenRef.current = next.accessToken;
    setSessionState(next);
    setAuthNotice(null);
  }, []);

  const logout = useCallback(() => {
    tokenRef.current = null;
    setSessionState(null);
    setAuthNotice(null);
  }, []);

  const handleUnauthorized = useCallback(() => {
    tokenRef.current = null;
    setSessionState(null);
    setAuthNotice(UNAUTHORIZED_NOTICE);
  }, []);

  const clearAuthNotice = useCallback(() => {
    setAuthNotice(null);
  }, []);

  tokenRef.current = session?.accessToken ?? null;
  configureApiAuth({
    getToken: () => tokenRef.current,
    onUnauthorized: handleUnauthorized,
  });

  const value = useMemo<AuthContextValue>(
    () => ({
      session,
      authNotice,
      setSession,
      logout,
      clearAuthNotice,
    }),
    [session, authNotice, setSession, logout, clearAuthNotice],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return ctx;
}

export function ProtectedRoute({ children }: { children: ReactNode }) {
  const { session } = useAuth();
  const location = useLocation();

  if (!session) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }

  return <>{children}</>;
}
