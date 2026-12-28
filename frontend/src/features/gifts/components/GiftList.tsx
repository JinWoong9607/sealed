import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { LockEnvelopeIcon } from '@/components/icons/SealIcons';
import { formatTimestamp } from '@/lib/date';
import { ApiError } from '@/types/api';
import { getGifts } from '../api/get-gifts';
import type { GiftBoxTab, GiftSummary } from '../types';
import { GiftStatusBadge } from './GiftStatusBadge';

export function GiftList() {
  const [tab, setTab] = useState<GiftBoxTab>('sent');
  const [gifts, setGifts] = useState<GiftSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadGifts = useCallback(async (targetTab: GiftBoxTab) => {
    setLoading(true);
    setError(null);
    try {
      const items = await getGifts(targetTab);
      setGifts(items);
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '선물 목록을 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadGifts(tab);
  }, [tab, loadGifts]);

  return (
    <div className="card">
      <div className="tabs" role="tablist" aria-label="선물함 구분">
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'sent'}
          className={tab === 'sent' ? 'tab tab--active' : 'tab'}
          onClick={() => setTab('sent')}
        >
          보낸 선물
        </button>
        <button
          type="button"
          role="tab"
          aria-selected={tab === 'received'}
          className={tab === 'received' ? 'tab tab--active' : 'tab'}
          onClick={() => setTab('received')}
        >
          받은 선물
        </button>
        <button
          type="button"
          className="btn btn--ghost"
          style={{ marginLeft: 'auto', alignSelf: 'center', marginBottom: 6 }}
          onClick={() => void loadGifts(tab)}
          disabled={loading}
        >
          새로고침
        </button>
      </div>

      {error && (
        <div role="alert" className="alert alert--error">
          {error}
        </div>
      )}

      {loading ? (
        <p className="muted">목록을 불러오는 중...</p>
      ) : gifts.length === 0 ? (
        <div className="empty-state">
          <LockEnvelopeIcon size={44} />
          <p>{tab === 'sent' ? '보낸 선물이 아직 없습니다.' : '받은 선물이 아직 없습니다.'}</p>
        </div>
      ) : (
        <ul className="gift-list">
          {gifts.map((gift) => (
            <li key={gift.id} className="gift-item">
              <div>
                <h2 className="gift-item__title">
                  <Link to={`/gifts/${gift.id}`} className="gift-link">
                    {gift.title}
                  </Link>
                </h2>
                <p className="gift-item__meta">
                  #{gift.id} · 발신자 #{gift.senderId} → 수신자 #{gift.recipientId} · 공개 시각{' '}
                  {formatTimestamp(gift.revealAt)}
                </p>
              </div>
              <GiftStatusBadge status={gift.status} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
