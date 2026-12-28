import { useEffect, useState } from 'react';
import { useAuth } from '@/lib/auth';
import { ApiError } from '@/types/api';
import { demoLogin } from '../api/demo-login';
import { getDemoAccounts } from '../api/get-demo-accounts';
import type { DemoAccount } from '../types';

interface DemoLoginFormProps {
  onSuccess: () => void;
}

export function DemoLoginForm({ onSuccess }: DemoLoginFormProps) {
  const { setSession, authNotice, clearAuthNotice } = useAuth();
  const [accounts, setAccounts] = useState<DemoAccount[]>([]);
  const [loadingAccounts, setLoadingAccounts] = useState(true);
  const [submittingKey, setSubmittingKey] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    setLoadingAccounts(true);
    setError(null);
    getDemoAccounts()
      .then((list) => {
        if (!cancelled) setAccounts(list);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setError(
            err instanceof ApiError
              ? err.message
              : '데모 계정 목록을 불러오지 못했습니다. auth-service의 demo 프로필을 확인하세요.',
          );
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingAccounts(false);
      });

    return () => {
      cancelled = true;
    };
  }, []);

  const handleLogin = async (accountKey: string) => {
    clearAuthNotice();
    setError(null);
    setSubmittingKey(accountKey);
    try {
      const response = await demoLogin(accountKey);
      setSession({
        accessToken: response.accessToken,
        account: response.account,
      });
      onSuccess();
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '데모 로그인에 실패했습니다.');
    } finally {
      setSubmittingKey(null);
    }
  };

  return (
    <div className="card auth-card">
      <h1 className="page-title">Sealed 데모 로그인</h1>
      <p className="page-subtitle">
        미리 정의된 테스트 계정 중 하나를 선택해 JWT 세션을 시작하세요. 토큰은 메모리에만 보관됩니다.
      </p>

      {authNotice && (
        <div role="alert" className="alert alert--error">
          {authNotice}
        </div>
      )}

      {error && (
        <div role="alert" className="alert alert--error">
          {error}
        </div>
      )}

      {loadingAccounts ? (
        <p className="muted">데모 계정 목록을 불러오는 중...</p>
      ) : (
        <div className="account-list">
          {accounts.map((acc) => (
            <button
              key={acc.account}
              type="button"
              className="account-btn"
              disabled={submittingKey !== null}
              onClick={() => handleLogin(acc.account)}
            >
              <span>
                <span className="account-btn__title">{acc.displayName}</span>
                <span className="account-btn__meta">
                  계정: {acc.account} · 역할: {acc.role} · ID #{acc.userId}
                </span>
              </span>
              <span className="btn btn--primary">
                {submittingKey === acc.account ? '로그인 중...' : '로그인'}
              </span>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
