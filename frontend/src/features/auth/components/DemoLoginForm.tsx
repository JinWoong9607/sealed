import { useEffect, useState } from 'react';
import { ArrowRightIcon, WaxSealIcon } from '@/components/icons/SealIcons';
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
      <div className="auth-hero">
        <WaxSealIcon size={42} />
        <div>
          <span className="auth-eyebrow">Time-Sealed Gift Service</span>
          <h1 className="page-title">Sealed 데모 로그인</h1>
        </div>
      </div>
      <p className="page-subtitle">
        미리 정의된 발신자·수신자 테스트 계정 중 하나를 선택해 세션을 시작하세요.
      </p>

      {authNotice && (
        <div role="alert" className="alert alert--error" style={{ marginTop: 16 }}>
          {authNotice}
        </div>
      )}

      {error && (
        <div role="alert" className="alert alert--error" style={{ marginTop: 16 }}>
          {error}
        </div>
      )}

      {loadingAccounts ? (
        <div className="account-list" role="status">
          <span className="muted">데모 계정 목록을 불러오는 중...</span>
        </div>
      ) : (
        <div className="account-list">
          {accounts.map((acc) => {
            const isSender = acc.role === 'SENDER';
            return (
              <button
                key={acc.account}
                type="button"
                className="account-btn"
                disabled={submittingKey !== null}
                onClick={() => handleLogin(acc.account)}
              >
                <span className="account-btn__left">
                  <span
                    className={`account-btn__role-dot ${
                      isSender ? 'account-btn__role-dot--sender' : 'account-btn__role-dot--recipient'
                    }`}
                    aria-hidden="true"
                  >
                    {isSender ? '발신' : '수신'}
                  </span>
                  <span>
                    <span className="account-btn__title">{acc.displayName}</span>
                    <span className="account-btn__meta">
                      {acc.account} · {acc.role} · ID #{acc.userId}
                    </span>
                  </span>
                </span>
                <span className="btn btn--primary">
                  {submittingKey === acc.account ? '로그인 중...' : '입장'}
                  <ArrowRightIcon size={14} />
                </span>
              </button>
            );
          })}
        </div>
      )}

      <div className="auth-security-note">
        <span>JWT 메모리 전용 보관 (Web Storage 미사용)</span>
        <span>demo 프로필 전용</span>
      </div>
    </div>
  );
}
