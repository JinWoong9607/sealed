export type GiftStatus = 'PAYMENT_PENDING' | 'SCHEDULED' | 'REVEALED' | 'CANCELED';

export interface GiftSummary {
  id: number;
  senderId: number;
  recipientId: number;
  title: string;
  createdAt: string;
  revealAt: string;
  status: GiftStatus;
}

export interface GiftDetail extends GiftSummary {
  content?: string;
}

export interface CreateGiftInput {
  recipientId: number;
  title: string;
  content: string;
  revealAt: string;
}

export type GiftBoxTab = 'sent' | 'received';
