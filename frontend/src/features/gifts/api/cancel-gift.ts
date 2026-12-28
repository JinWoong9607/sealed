import { apiRequest } from '@/lib/api-client';

export function cancelGift(id: number): Promise<void> {
  return apiRequest<void>(`/api/sealeds/${id}/cancel`, {
    method: 'POST',
  });
}
