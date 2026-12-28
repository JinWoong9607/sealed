export interface NotificationItem {
  id: number;
  giftId: number;
  notificationType: string;
  createdAt: string;
  readAt: string | null;
}

export interface UnreadCountResponse {
  count: number;
}
