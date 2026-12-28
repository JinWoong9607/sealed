import { apiRequest } from '@/lib/api-client';
import type { GiftBoxTab, GiftSummary } from '../types';

export function getGifts(tab: GiftBoxTab): Promise<GiftSummary[]> {
  return apiRequest<GiftSummary[]>(`/api/sealeds/${tab}`, {
    method: 'GET',
  });
}
