import { apiRequest } from '@/lib/api-client';
import type { CreateGiftInput, GiftDetail } from '../types';

export function createGift(input: CreateGiftInput, idempotencyKey: string): Promise<GiftDetail> {
  return apiRequest<GiftDetail>('/api/sealeds', {
    method: 'POST',
    headers: {
      'Idempotency-Key': idempotencyKey,
    },
    body: JSON.stringify(input),
  });
}
