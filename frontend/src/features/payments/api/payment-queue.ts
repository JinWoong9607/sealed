import { apiRequest } from '@/lib/api-client';
import type { QueueEntry } from '../types';

export function joinPaymentQueue(giftId: number): Promise<QueueEntry> {
  return apiRequest<QueueEntry>(`/api/sealeds/${giftId}/payment-queue`, {
    method: 'POST',
  });
}

export function pollPaymentQueue(giftId: number): Promise<QueueEntry> {
  return apiRequest<QueueEntry>(`/api/sealeds/${giftId}/payment-queue`, {
    method: 'GET',
  });
}

export function leavePaymentQueue(giftId: number): Promise<void> {
  return apiRequest<void>(`/api/sealeds/${giftId}/payment-queue`, {
    method: 'DELETE',
  });
}
