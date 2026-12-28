export interface QueueEntry {
  status: 'WAITING' | 'ADMITTED';
  rank: number | null;
  token: string | null;
}

export type PaymentStatus =
  | 'PROCESSING'
  | 'UNKNOWN'
  | 'FAILED'
  | 'PAID'
  | 'REFUND_PENDING'
  | 'REFUNDED';

export interface Payment {
  id: string;
  giftId: number;
  amount: number;
  status: PaymentStatus;
}
