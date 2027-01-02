import { apiRequest } from '@/lib/api-client';
import type { Draft, Message, Page, Room } from '../types';

const path = (id: number) => '/api/chat/rooms/' + id;

export const openRoom = (giftId: number, signal: AbortSignal) =>
  apiRequest<Room>('/api/gifts/' + giftId + '/chat/room', { method: 'POST', signal });

export const getPage = (id: number, after: number, signal: AbortSignal) =>
  apiRequest<Page>(path(id) + '/messages?afterSeq=' + after + '&limit=50', { signal });

export const updateRead = (id: number, lastReadSeq: number) =>
  apiRequest(path(id) + '/read', { method: 'PUT', body: JSON.stringify({ lastReadSeq }) });

export const postMessage = (id: number, draft: Draft) =>
  apiRequest<Message>(path(id) + '/messages', { method: 'POST', body: JSON.stringify(draft) });
