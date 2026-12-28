import { useState } from 'react';
import { AuthedLayout } from '@/app/components/AuthedLayout';
import { NotificationList } from '@/features/notifications';

export function NotificationsRoute() {
  const [refreshKey, setRefreshKey] = useState(0);

  return (
    <AuthedLayout unreadRefreshKey={refreshKey}>
      <div className="page-header">
        <div>
          <h1 className="page-title">알림</h1>
          <p className="page-subtitle">선물 공개 알림과 읽음 상태를 확인합니다.</p>
        </div>
      </div>
      <NotificationList onUnreadChange={() => setRefreshKey((prev) => prev + 1)} />
    </AuthedLayout>
  );
}
