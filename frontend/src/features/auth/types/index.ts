import type { AuthAccount } from '@/lib/auth';

export type DemoAccount = AuthAccount;

export interface DemoLoginResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  account: DemoAccount;
}
