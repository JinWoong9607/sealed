import { apiRequest } from '@/lib/api-client';
import type { NotificationItem, UnreadCountResponse } from '../types';

export function getNotifications(limit?: number): Promise<NotificationItem[]> {
  const query = limit !== undefined ? `?limit=${limit}` : '';
  return apiRequest<NotificationItem[]>(`/api/notifications${query}`, {
    method: 'GET',
  });
}

export function getUnreadCount(): Promise<UnreadCountResponse> {
  return apiRequest<UnreadCountResponse>('/api/notifications/unread-count', {
    method: 'GET',
  });
}

export function markNotificationRead(id: number): Promise<void> {
  return apiRequest<void>(`/api/notifications/${id}/read`, {
    method: 'PATCH',
  });
}
