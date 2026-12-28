import { apiRequest } from '@/lib/api-client';
import type { GiftDetail } from '../types';

export function getGift(id: number): Promise<GiftDetail> {
  return apiRequest<GiftDetail>(`/api/sealeds/${id}`, {
    method: 'GET',
  });
}
