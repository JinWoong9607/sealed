import { apiRequest } from '@/lib/api-client';
import type { DemoAccount } from '../types';

export function getDemoAccounts(): Promise<DemoAccount[]> {
  return apiRequest<DemoAccount[]>('/api/auth/demo-accounts', {
    method: 'GET',
    auth: false,
  });
}
