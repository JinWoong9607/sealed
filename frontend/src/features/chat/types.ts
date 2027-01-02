export type Room = {
  id: number;
  giftId: number;
  lastSeq: number;
  createdAt: string;
  lastReadSeq?: number;
  unreadCount?: number;
};
export type Draft = { clientMsgId: string; content: string };
export type Message = Draft & {
  id: number;
  roomId: number;
  senderId: number;
  seq: number;
  createdAt: string;
};
export type Page = { messages: Message[]; nextCursor: number | null };
export type Connection = '연결됨' | '재연결 중' | '오프라인';
