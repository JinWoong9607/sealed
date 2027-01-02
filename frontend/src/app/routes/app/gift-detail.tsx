import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { AuthedLayout } from '@/app/components/AuthedLayout';
import {
  cancelGift,
  getGift,
  GiftDetailCard,
  GiftTimeline,
  type GiftDetail,
} from '@/features/gifts';
import {
  lookupPayment,
  PaymentCheckoutPanel,
  type Payment,
} from '@/features/payments';
import { useAuth } from '@/lib/auth';
import { ApiError } from '@/types/api';

export function GiftDetailRoute() {
  const { giftId: rawId } = useParams<{ giftId: string }>();
  const { session } = useAuth();
  const giftId = Number(rawId);

  const [gift, setGift] = useState<GiftDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [canceling, setCanceling] = useState(false);
  const [cancelError, setCancelError] = useState<string | null>(null);
  const [payment, setPayment] = useState<Payment | null>(null);
  const [paymentKey, setPaymentKey] = useState<string | null>(null);

  const loadGift = useCallback(async () => {
    if (!Number.isInteger(giftId) || giftId <= 0) {
      setError('유효하지 않은 선물 ID입니다.');
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const detail = await getGift(giftId);
      setGift(detail);
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '선물 정보를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [giftId]);

  useEffect(() => {
    void loadGift();
  }, [loadGift]);

  const handlePaymentChange = useCallback(
    (nextPayment: Payment, key: string) => {
      setPayment(nextPayment);
      setPaymentKey(key);
      if (nextPayment.status === 'PAID') {
        void loadGift();
      }
    },
    [loadGift],
  );

  const handleCancel = async () => {
    if (!gift) return;
    setCanceling(true);
    setCancelError(null);
    try {
      await cancelGift(gift.id);
      await loadGift();
      if (paymentKey) {
        const updatedPayment = await lookupPayment(gift.id, paymentKey);
        setPayment(updatedPayment);
      }
    } catch (err: unknown) {
      setCancelError(err instanceof ApiError ? err.message : '선물 취소에 실패했습니다.');
    } finally {
      setCanceling(false);
    }
  };

  const viewerId = session?.account.userId ?? 0;
  const isSender = gift !== null && gift.senderId === viewerId;

  return (
    <AuthedLayout>
      <div className="page-header">
        <div>
          <h1 className="page-title">선물 상세</h1>
          <p className="page-subtitle">결제 대기열·입장권 결제·취소/환불 및 공개 상태를 확인합니다.</p>
        </div>
        <Link to="/gifts" className="btn btn--ghost">
          목록으로
        </Link>
      </div>

      {error && (
        <div role="alert" className="alert alert--error">
          {error}
        </div>
      )}

      {loading ? (
        <div className="card">
          <p className="muted">선물 정보를 불러오는 중...</p>
        </div>
      ) : (
        gift && (
          <div className="detail-grid">
            <div className="stack">
              <GiftDetailCard
                gift={gift}
                viewerId={viewerId}
                canceling={canceling}
                cancelError={cancelError}
                onCancel={() => void handleCancel()}
              />

              <Link className="btn btn--ghost" to={`/gifts/${gift.id}/chat`}>
                선물 채팅
              </Link>

              {isSender && (
                <PaymentCheckoutPanel
                  giftId={gift.id}
                  giftStatus={gift.status}
                  externalPayment={payment}
                  externalPaymentKey={paymentKey}
                  onPaymentChange={handlePaymentChange}
                />
              )}
            </div>

            <GiftTimeline gift={gift} paymentStatus={payment?.status ?? null} />
          </div>
        )
      )}
    </AuthedLayout>
  );
}
