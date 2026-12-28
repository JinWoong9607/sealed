import { apiRequest } from '@/lib/api-client';
import type { DemoLoginResponse } from '../types';

export function demoLogin(account: string): Promise<DemoLoginResponse> {
  return apiRequest<DemoLoginResponse>('/api/auth/demo-login', {
    method: 'POST',
    auth: false,
    body: JSON.stringify({ account }),
  });
}
