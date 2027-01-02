import { useState } from 'react';
import { Link } from 'react-router-dom';
import { LockEnvelopeIcon } from '@/components/icons/SealIcons';
import { formatTimestamp } from '@/lib/date';
import { ApiError } from '@/types/api';
import * as Tabs from '@radix-ui/react-tabs';
import { useGiftList } from '../hooks/queries';
import { Button } from '@/components/ui/Button';
import type { GiftBoxTab } from '../types';
import { GiftStatusBadge } from './GiftStatusBadge';

export function GiftList() {
  const [tab, setTab] = useState<GiftBoxTab>('sent');
  const { data: gifts = [], isLoading: loading, isFetching, refetch, error: failure } = useGiftList(tab);
  const error = failure instanceof ApiError ? failure.message : failure && '선물 목록을 불러오지 못했습니다.';

  return (
    <Tabs.Root className="card" value={tab} onValueChange={value => setTab(value as GiftBoxTab)}>
      <div className="flex items-center justify-between gap-2">
        <Tabs.List className="tabs" aria-label="선물함 구분">
          <Tabs.Trigger className="tab" value="sent">보낸 선물</Tabs.Trigger>
          <Tabs.Trigger className="tab" value="received">받은 선물</Tabs.Trigger>
        </Tabs.List>
        <Button tone="ghost" onClick={() => void refetch()} disabled={isFetching}>새로고침</Button>
      </div>
      <Tabs.Content value={tab} className="gift-list-panel">
        {error && (
          <div role="alert" className="alert alert--error">
            {error}
          </div>
        )}

        {error ? null : loading ? (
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
      </Tabs.Content>
    </Tabs.Root>
  );
}
