import { useCallback, useEffect, useRef, useState } from 'react';
import { TicketIcon } from '@/components/icons/SealIcons';
import { createUuid } from '@/lib/uuid';
import { ApiError } from '@/types/api';
import { joinPaymentQueue, leavePaymentQueue, pollPaymentQueue } from '../api/payment-queue';
import { lookupPayment, submitPayment } from '../api/payments';
import type { Payment, QueueEntry } from '../types';
import { PaymentStatusBadge } from './PaymentStatusBadge';

type QueuePhase = 'idle' | 'joining' | 'waiting' | 'admitted' | 'full' | 'unavailable';

interface PaymentCheckoutPanelProps {
  giftId: number;
  giftStatus: string;
  defaultAmount?: number;
  pollIntervalMs?: number;
  lookupIntervalMs?: number;
  maxQueueFullRetries?: number;
  maxLookupAttempts?: number;
  externalPayment?: Payment | null;
  externalPaymentKey?: string | null;
  onPaymentChange?: (payment: Payment, paymentKey: string) => void;
}

function isUnresolved(payment: Payment | null): boolean {
  return payment?.status === 'PROCESSING' || payment?.status === 'UNKNOWN';
}

export function PaymentCheckoutPanel({
  giftId,
  giftStatus,
  defaultAmount = 700,
  pollIntervalMs = 1000,
  lookupIntervalMs = 1500,
  maxQueueFullRetries = 3,
  maxLookupAttempts = 5,
  externalPayment,
  externalPaymentKey,
  onPaymentChange,
}: PaymentCheckoutPanelProps) {
  const [queuePhase, setQueuePhase] = useState<QueuePhase>('idle');
  const [rank, setRank] = useState<number | null>(null);
  // Keep admission token strictly in component memory for this checkout flow only.
  const [admissionToken, setAdmissionToken] = useState<string | null>(null);
  const [waitStartedAt, setWaitStartedAt] = useState<number | null>(null);
  const [elapsedSec, setElapsedSec] = useState(0);
  const [queueFullRetries, setQueueFullRetries] = useState(0);
  const [queueNotice, setQueueNotice] = useState<string | null>(null);

  const [amountInput, setAmountInput] = useState(String(defaultAmount));
  const [paying, setPaying] = useState(false);
  const [recovering, setRecovering] = useState(false);
  const [lookupAttempts, setLookupAttempts] = useState(0);
  const [payment, setPayment] = useState<Payment | null>(externalPayment ?? null);
  const [paymentKey, setPaymentKey] = useState<string | null>(externalPaymentKey ?? null);
  const [manualKeyInput, setManualKeyInput] = useState('');
  const [paymentNotice, setPaymentNotice] = useState<string | null>(null);
  const [paymentError, setPaymentError] = useState<string | null>(null);

  const paymentKeyRef = useRef<string | null>(externalPaymentKey ?? null);

  useEffect(() => {
    if (externalPayment !== undefined) {
      setPayment(externalPayment);
    }
  }, [externalPayment]);

  useEffect(() => {
    if (externalPaymentKey) {
      paymentKeyRef.current = externalPaymentKey;
      setPaymentKey(externalPaymentKey);
    }
  }, [externalPaymentKey]);

  const applyQueueEntry = useCallback((entry: QueueEntry) => {
    if (entry.status === 'ADMITTED' && entry.token) {
      setQueuePhase('admitted');
      setRank(null);
      setAdmissionToken(entry.token);
      setQueueNotice(null);
      return;
    }
    setQueuePhase('waiting');
    setRank(entry.rank);
    setAdmissionToken(null);
    setQueueNotice(null);
  }, []);

  const handleQueueError = useCallback((err: unknown, isRetry: boolean) => {
    if (err instanceof ApiError) {
      if (err.status === 429) {
        setQueuePhase('full');
        setQueueFullRetries((prev) => (isRetry ? prev + 1 : 0));
        setQueueNotice('대기열 정원이 가득 찼습니다 (429). 잠시 후 다시 진입을 시도해 주세요.');
        return;
      }
      if (err.status === 503) {
        setQueuePhase('unavailable');
        setQueueNotice('결제 대기열 서비스를 일시적으로 이용할 수 없습니다 (503). 잠시 후 다시 시도해 주세요.');
        return;
      }
      if (err.status === 409) {
        setQueuePhase('idle');
        setQueueNotice('현재 선물은 결제 대기열에 진입할 수 없는 상태입니다 (409).');
        return;
      }
      setQueuePhase('idle');
      setQueueNotice(err.message);
      return;
    }
    setQueuePhase('unavailable');
    setQueueNotice('대기열 요청 중 네트워크 오류가 발생했습니다.');
  }, []);

  const enterQueue = useCallback(
    async (isRetry = false) => {
      setQueueNotice(null);
      setPaymentError(null);
      setQueuePhase('joining');
      try {
        const entry = await joinPaymentQueue(giftId);
        setWaitStartedAt((prev) => prev ?? Date.now());
        setQueueFullRetries(0);
        applyQueueEntry(entry);
      } catch (err: unknown) {
        handleQueueError(err, isRetry);
      }
    },
    [giftId, applyQueueEntry, handleQueueError],
  );

  const handleLeaveQueue = async () => {
    setQueueNotice(null);
    try {
      await leavePaymentQueue(giftId);
    } finally {
      setQueuePhase('idle');
      setRank(null);
      setAdmissionToken(null);
      setWaitStartedAt(null);
      setElapsedSec(0);
    }
  };

  // Poll queue while WAITING (real server rank only; never fabricate rank decrements).
  useEffect(() => {
    if (queuePhase !== 'waiting') return;
    let active = true;
    const timer = window.setInterval(() => {
      void pollPaymentQueue(giftId)
        .then((entry) => {
          if (active) applyQueueEntry(entry);
        })
        .catch((err: unknown) => {
          if (active) handleQueueError(err, false);
        });
    }, pollIntervalMs);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [queuePhase, giftId, pollIntervalMs, applyQueueEntry, handleQueueError]);

  // Client elapsed timer while waiting in queue.
  useEffect(() => {
    if (queuePhase !== 'waiting' || waitStartedAt === null) return;
    setElapsedSec(Math.floor((Date.now() - waitStartedAt) / 1000));
    const timer = window.setInterval(() => {
      setElapsedSec(Math.floor((Date.now() - waitStartedAt) / 1000));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [queuePhase, waitStartedAt]);

  const runLookupOnce = useCallback(
    async (keyToCheck: string): Promise<Payment | null> => {
      try {
        const resolved = await lookupPayment(giftId, keyToCheck);
        setPayment(resolved);
        setPaymentKey(keyToCheck);
        paymentKeyRef.current = keyToCheck;
        onPaymentChange?.(resolved, keyToCheck);
        if (!isUnresolved(resolved)) {
          setRecovering(false);
          setPaymentNotice(null);
        }
        return resolved;
      } catch (err: unknown) {
        if (err instanceof ApiError && err.status === 404) {
          setPaymentError('해당 멱등키의 결제 기록을 찾을 수 없습니다 (404).');
          setRecovering(false);
          return null;
        }
        setPaymentNotice('결제 상태 조회 중 일시 오류가 발생했습니다. 기존 키로 다시 조회할 수 있습니다.');
        return null;
      }
    },
    [giftId, onPaymentChange],
  );

  // Bounded recovery polling for PROCESSING / UNKNOWN / lost response using the SAME Idempotency-Key.
  useEffect(() => {
    if (!recovering || !paymentKey) return;
    if (lookupAttempts >= maxLookupAttempts) {
      setRecovering(false);
      setPaymentNotice(
        `자동 상태 재조회 한도(${maxLookupAttempts}회)에 도달했습니다. 새 키를 발급하지 말고 기존 키로 상태를 다시 조회해 주세요.`,
      );
      return;
    }
    let active = true;
    const timer = window.setTimeout(() => {
      setLookupAttempts((prev) => prev + 1);
      void runLookupOnce(paymentKey).then((res) => {
        if (!active) return;
        if (res && !isUnresolved(res)) {
          setRecovering(false);
        }
      });
    }, lookupIntervalMs);
    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [recovering, paymentKey, lookupAttempts, maxLookupAttempts, lookupIntervalMs, runLookupOnce]);

  const handlePay = async () => {
    if (!admissionToken) {
      setPaymentError('유효한 입장권이 없습니다. 대기열에 먼저 진입해 주세요.');
      return;
    }
    const parsedAmount = Number(amountInput);
    if (!Number.isInteger(parsedAmount) || parsedAmount <= 0) {
      setPaymentError('결제 금액은 양의 정수여야 합니다.');
      return;
    }

    setPaymentError(null);
    setPaymentNotice(null);
    setPaying(true);

    const key = paymentKeyRef.current ?? createUuid();
    paymentKeyRef.current = key;
    setPaymentKey(key);

    try {
      const result = await submitPayment(giftId, parsedAmount, admissionToken, key);
      setPayment(result);
      setAdmissionToken(null);
      setQueuePhase('idle');
      onPaymentChange?.(result, key);

      if (isUnresolved(result)) {
        setLookupAttempts(0);
        setRecovering(true);
        setPaymentNotice(
          `결제 결과가 확정되지 않았습니다 (${result.status}). 기존 멱등키(${key})로 제한 재조회를 진행합니다.`,
        );
      }
    } catch (err: unknown) {
      if (err instanceof ApiError) {
        if (err.status === 403) {
          setAdmissionToken(null);
          setQueuePhase('idle');
          setPaymentError(
            '입장권이 유효하지 않거나 만료되었습니다 (403). 대기열에서 새 입장권을 발급받아 주세요.',
          );
          return;
        }
        if (err.status === 409) {
          setPaymentError(
            '결제할 수 없는 상태이거나 중복 요청 충돌입니다 (409). 기존 결제 상태 또는 선물 상태를 확인해 주세요.',
          );
          return;
        }
        if (err.status >= 500) {
          setLookupAttempts(0);
          setRecovering(true);
          setPaymentNotice(
            `결제 응답을 받지 못했습니다 (HTTP ${err.status}). 새 키를 발급하지 않고 기존 멱등키(${key})로 상태를 재조회합니다.`,
          );
          return;
        }
        setPaymentError(err.message);
      } else {
        setLookupAttempts(0);
        setRecovering(true);
        setPaymentNotice(
          `결제 응답이 유실되었습니다. 새 키를 발급하지 않고 기존 멱등키(${key})로 상태를 재조회합니다.`,
        );
      }
    } finally {
      setPaying(false);
    }
  };

  const handleExplicitRetryAfterFailed = async () => {
    paymentKeyRef.current = null;
    setPaymentKey(null);
    setPayment(null);
    setAdmissionToken(null);
    setPaymentError(null);
    setPaymentNotice(null);
    setRecovering(false);
    setLookupAttempts(0);
    await enterQueue(false);
  };

  const handleManualLookup = async () => {
    const key = (manualKeyInput.trim() || paymentKey || '').trim();
    if (!key) return;
    setPaymentError(null);
    await runLookupOnce(key);
  };

  const canEnterQueue =
    giftStatus === 'PAYMENT_PENDING' &&
    (!payment || payment.status === 'FAILED') &&
    !recovering;

  const queueFullLimitReached = queueFullRetries >= maxQueueFullRetries;

  return (
    <section className="card" aria-label="결제 대기열 및 결제">
      <div className="page-header" style={{ marginBottom: 14 }}>
        <h2 className="section-title">결제 대기열 · 입장권 결제</h2>
        {payment && <PaymentStatusBadge status={payment.status} />}
      </div>

      {queueNotice && (
        <div role="alert" className="alert alert--error">
          {queueNotice}
        </div>
      )}

      {paymentError && (
        <div role="alert" className="alert alert--error">
          {paymentError}
        </div>
      )}

      {paymentNotice && (
        <div role="status" className="alert alert--warn">
          {paymentNotice}
        </div>
      )}

      {queuePhase === 'waiting' && (
        <div className="queue-box">
          <p className="queue-box__metric">
            <span className="pulse-dot" aria-hidden="true" />
            대기 순번: {rank !== null ? `${rank}번` : '확인 중'} · 경과 시간: {elapsedSec}초
          </p>
          <p className="muted" style={{ margin: '6px 0 12px' }}>
            서버에서 전달된 실제 대기 순번을 주기적으로 조회합니다.
          </p>
          <button type="button" className="btn btn--ghost" onClick={handleLeaveQueue}>
            대기열 이탈
          </button>
        </div>
      )}

      {queuePhase === 'full' && (
        <div className="queue-box">
          {queueFullLimitReached ? (
            <p className="muted" style={{ margin: '0 0 10px' }}>
              자동·연속 재시도 한도({maxQueueFullRetries}회)에 도달했습니다. 잠시 후 다시 확인해 주세요.
            </p>
          ) : (
            <p className="muted" style={{ margin: '0 0 10px' }}>
              정원 초과 재시도 {queueFullRetries}/{maxQueueFullRetries}
            </p>
          )}
          <button
            type="button"
            className="btn btn--primary"
            disabled={queueFullLimitReached}
            onClick={() => void enterQueue(true)}
          >
            다시 진입 시도 ({queueFullRetries}/{maxQueueFullRetries})
          </button>
        </div>
      )}

      {queuePhase === 'admitted' && admissionToken && (
        <div className="queue-box queue-box--ticket">
          <p className="queue-box__metric">
            <TicketIcon size={18} />
            입장권이 발급되었습니다 (메모리 보관 중)
          </p>
          <div className="form-actions" style={{ marginTop: 12, flexWrap: 'wrap' }}>
            <label htmlFor="paymentAmount" className="muted">
              결제 금액
            </label>
            <input
              id="paymentAmount"
              type="number"
              min={1}
              value={amountInput}
              onChange={(e) => setAmountInput(e.target.value)}
              style={{ width: 120, padding: '8px 10px', borderRadius: 8, border: '1px solid var(--border)' }}
            />
            <button type="button" className="btn btn--primary" disabled={paying} onClick={() => void handlePay()}>
              {paying ? '결제 처리 중...' : '입장권으로 결제하기'}
            </button>
            <button type="button" className="btn btn--ghost" disabled={paying} onClick={handleLeaveQueue}>
              대기열 이탈
            </button>
          </div>
        </div>
      )}

      {(queuePhase === 'idle' || queuePhase === 'unavailable' || queuePhase === 'joining') &&
        canEnterQueue && (
          <div className="form-actions" style={{ marginTop: 8 }}>
            {payment?.status === 'FAILED' ? (
              <button
                type="button"
                className="btn btn--primary"
                disabled={queuePhase === 'joining'}
                onClick={() => void handleExplicitRetryAfterFailed()}
              >
                새 키로 재결제 (대기열 재입장)
              </button>
            ) : (
              <button
                type="button"
                className="btn btn--primary"
                disabled={queuePhase === 'joining'}
                onClick={() => void enterQueue(false)}
              >
                {queuePhase === 'joining' ? '대기열 진입 중...' : '결제 대기열 진입'}
              </button>
            )}
          </div>
        )}

      {paymentKey && (
        <div className="payment-meta">
          <p className="muted" style={{ margin: '12px 0 8px' }}>
            현재 결제 멱등키: <code>{paymentKey}</code>
            {payment ? ` · 금액 ${payment.amount}원` : ''}
          </p>
          <button
            type="button"
            className="btn btn--ghost"
            onClick={() => void runLookupOnce(paymentKey)}
          >
            결제·환불 상태 다시 조회
          </button>
        </div>
      )}

      {!paymentKey && (giftStatus === 'SCHEDULED' || giftStatus === 'CANCELED') && (
        <div className="payment-meta" style={{ marginTop: 12 }}>
          <p className="muted" style={{ margin: '0 0 8px' }}>
            결제 멱등키로 환불·결제 상태를 직접 조회할 수 있습니다.
          </p>
          <div className="form-actions">
            <input
              type="text"
              aria-label="결제 멱등키 조회"
              placeholder="Idempotency-Key 입력"
              value={manualKeyInput}
              onChange={(e) => setManualKeyInput(e.target.value)}
              style={{ flex: 1, padding: '8px 10px', borderRadius: 8, border: '1px solid var(--border)' }}
            />
            <button type="button" className="btn btn--ghost" onClick={() => void handleManualLookup()}>
              상태 조회
            </button>
          </div>
        </div>
      )}
    </section>
  );
}
