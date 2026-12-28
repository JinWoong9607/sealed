import { ClockIcon, LockEnvelopeIcon } from '@/components/icons/SealIcons';
import { formatTimestamp } from '@/lib/date';
import type { GiftDetail } from '../types';
import { GiftStatusBadge } from './GiftStatusBadge';

interface GiftDetailCardProps {
  gift: GiftDetail;
  viewerId: number;
  canceling: boolean;
  cancelError: string | null;
  onCancel: () => void;
}

export function GiftDetailCard({
  gift,
  viewerId,
  canceling,
  cancelError,
  onCancel,
}: GiftDetailCardProps) {
  const isSender = gift.senderId === viewerId;
  const canCancel =
    isSender && (gift.status === 'PAYMENT_PENDING' || gift.status === 'SCHEDULED');

  return (
    <section className="card">
      <div className="page-header" style={{ marginBottom: 12 }}>
        <div>
          <h2 style={{ margin: 0, fontSize: '1.25rem' }}>{gift.title}</h2>
          <p className="gift-item__meta" style={{ marginTop: 4 }}>
            선물 #{gift.id} · 발신자 #{gift.senderId} → 수신자 #{gift.recipientId}
          </p>
        </div>
        <GiftStatusBadge status={gift.status} />
      </div>

      <div className="meta-pill-row">
        <span className="meta-pill">
          <ClockIcon size={14} /> 생성 {formatTimestamp(gift.createdAt)}
        </span>
        <span className="meta-pill">
          <ClockIcon size={14} /> 공개 {formatTimestamp(gift.revealAt)}
        </span>
      </div>

      {gift.content !== undefined ? (
        <div className="content-box">
          <p className="muted" style={{ margin: '0 0 8px', fontWeight: 600 }}>
            선물 본문
          </p>
          <p className="content-box__body">{gift.content}</p>
        </div>
      ) : gift.status === 'CANCELED' ? (
        <div className="locked-box">
          <LockEnvelopeIcon size={40} />
          <p className="locked-box__text">취소된 선물입니다. 본문이 공개되지 않습니다.</p>
        </div>
      ) : (
        <div className="locked-box">
          <LockEnvelopeIcon size={44} />
          <p className="locked-box__text">공개 시각 전까지 본문이 잠겨 있습니다.</p>
          <span className="muted">{formatTimestamp(gift.revealAt)} 이후 자동으로 열립니다.</span>
        </div>
      )}

      {cancelError && (
        <div role="alert" className="alert alert--error" style={{ marginTop: 14, marginBottom: 0 }}>
          {cancelError}
        </div>
      )}

      {canCancel && (
        <div className="form-actions" style={{ marginTop: 16 }}>
          <button
            type="button"
            className="btn btn--danger"
            disabled={canceling}
            onClick={onCancel}
          >
            {canceling ? '취소 처리 중...' : '선물 취소'}
          </button>
        </div>
      )}
    </section>
  );
}
