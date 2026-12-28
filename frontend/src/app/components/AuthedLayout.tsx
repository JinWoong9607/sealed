import type { ReactNode } from 'react';
import { AppLayout } from '@/components/layouts/AppLayout';
import { UnreadNotificationBadge } from '@/features/notifications';

export function AuthedLayout({
  children,
  unreadRefreshKey = 0,
}: {
  children: ReactNode;
  unreadRefreshKey?: number;
}) {
  return (
    <AppLayout notificationsBadge={<UnreadNotificationBadge refreshKey={unreadRefreshKey} />}>
      {children}
    </AppLayout>
  );
}
