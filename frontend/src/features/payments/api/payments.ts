import { apiRequest } from '@/lib/api-client';
import type { Payment } from '../types';

export function submitPayment(
  giftId: number,
  amount: number,
  admissionToken: string,
  idempotencyKey: string,
): Promise<Payment> {
  return apiRequest<Payment>(`/api/sealeds/${giftId}/payments`, {
    method: 'POST',
    headers: {
      'Admission-Token': admissionToken,
      'Idempotency-Key': idempotencyKey,
    },
    body: JSON.stringify({ amount }),
  });
}

export function lookupPayment(giftId: number, idempotencyKey: string): Promise<Payment> {
  return apiRequest<Payment>(`/api/sealeds/${giftId}/payments/${encodeURIComponent(idempotencyKey)}`, {
    method: 'GET',
  });
}
