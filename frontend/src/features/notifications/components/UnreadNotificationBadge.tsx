import { useEffect, useState } from 'react';
import { getUnreadCount } from '../api/notifications';

export function UnreadNotificationBadge({ refreshKey = 0 }: { refreshKey?: number }) {
  const [count, setCount] = useState<number | null>(null);

  useEffect(() => {
    let active = true;
    void getUnreadCount()
      .then((res) => {
        if (active) setCount(res.count);
      })
      .catch(() => {
        if (active) setCount(null);
      });
    return () => {
      active = false;
    };
  }, [refreshKey]);

  if (count === null || count <= 0) return null;
  return <span className="unread-pill">{count}</span>;
}
