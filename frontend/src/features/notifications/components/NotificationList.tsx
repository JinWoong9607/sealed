import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { formatTimestamp } from '@/lib/date';
import { ApiError } from '@/types/api';
import { getNotifications, getUnreadCount, markNotificationRead } from '../api/notifications';
import type { NotificationItem } from '../types';

export function NotificationList({ onUnreadChange }: { onUnreadChange?: () => void }) {
  const [items, setItems] = useState<NotificationItem[]>([]);
  const [unreadCount, setUnreadCount] = useState<number>(0);
  const [loading, setLoading] = useState(true);
  const [markingId, setMarkingId] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [list, unread] = await Promise.all([getNotifications(), getUnreadCount()]);
      setItems(list);
      setUnreadCount(unread.count);
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '알림을 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const handleMarkRead = async (id: number) => {
    setMarkingId(id);
    setError(null);
    try {
      await markNotificationRead(id);
      const unread = await getUnreadCount();
      setUnreadCount(unread.count);
      setItems((prev) =>
        prev.map((item) =>
          item.id === id ? { ...item, readAt: item.readAt ?? new Date().toISOString() } : item,
        ),
      );
      onUnreadChange?.();
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '알림 읽음 처리에 실패했습니다.');
    } finally {
      setMarkingId(null);
    }
  };

  return (
    <div className="card">
      <div className="page-header" style={{ marginBottom: 14 }}>
        <p className="muted" style={{ margin: 0 }}>
          안 읽은 알림 {unreadCount}건
        </p>
        <button type="button" className="btn btn--ghost" disabled={loading} onClick={() => void load()}>
          새로고침
        </button>
      </div>

      {error && (
        <div role="alert" className="alert alert--error">
          {error}
        </div>
      )}

      {loading ? (
        <p className="muted">알림을 불러오는 중...</p>
      ) : items.length === 0 ? (
        <p className="muted">도착한 알림이 없습니다.</p>
      ) : (
        <ul className="gift-list">
          {items.map((item) => (
            <li
              key={item.id}
              className={item.readAt ? 'gift-item' : 'gift-item gift-item--unread'}
            >
              <div>
                <p className="gift-item__title" style={{ fontWeight: 600 }}>
                  {item.notificationType === 'GIFT_REVEALED'
                    ? `선물 #${item.giftId}이(가) 공개되었습니다`
                    : `${item.notificationType} · 선물 #${item.giftId}`}
                </p>
                <p className="gift-item__meta">
                  도착: {formatTimestamp(item.createdAt)} ·{' '}
                  {item.readAt ? `읽음 (${formatTimestamp(item.readAt)})` : '안 읽음'}
                </p>
                <div style={{ marginTop: 8 }}>
                  <Link to={`/gifts/${item.giftId}`} className="nav-link" style={{ paddingLeft: 0 }}>
                    선물 #{item.giftId} 확인
                  </Link>
                </div>
              </div>
              {item.readAt ? (
                <span className="badge badge--canceled">읽음</span>
              ) : (
                <button
                  type="button"
                  className="btn btn--ghost"
                  disabled={markingId === item.id}
                  onClick={() => void handleMarkRead(item.id)}
                >
                  읽음 처리
                </button>
              )}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
