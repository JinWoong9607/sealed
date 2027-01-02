import { apiRequest } from '@/lib/api-client';
import type { GiftBoxTab, GiftSummary } from '../types';

export function getGifts(tab: GiftBoxTab, signal?: AbortSignal): Promise<GiftSummary[]> {
  return apiRequest<GiftSummary[]>(`/api/sealeds/${tab}`, {
    method: 'GET', signal,
  });
}
