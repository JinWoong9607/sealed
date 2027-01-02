import { Client } from '@stomp/stompjs';
import { useEffect, useRef, useState } from 'react';
import { buildApiUrl } from '@/config/env';
import { apiRequest } from '@/lib/api-client';
import { ApiError } from '@/types/api';

type Room = {
  id: number;
  giftId: number;
  lastSeq: number;
  createdAt: string;
  lastReadSeq?: number;
  unreadCount?: number;
};
type Draft = { clientMsgId: string; content: string };
type Message = Draft & {
  id: number;
  roomId: number;
  senderId: number;
  seq: number;
  createdAt: string;
};
type Page = { messages: Message[]; nextCursor: number | null };
type Connection = '연결됨' | '재연결 중' | '오프라인';

export function useChat(giftId: number, token: string) {
  const [messages, setMessages] = useState<Message[]>([]);
  const [connection, setConnection] = useState<Connection>('오프라인');
  const [room, setRoom] = useState<Room>();
  const [error, setError] = useState('');
  const [reload, setReload] = useState(0);
  const cursor = useRef(0);
  const seen = useRef(new Map<number, Message>());

  function merge(batch: Message[]) {
    if (!batch.length) return;
    for (const message of batch) seen.current.set(message.seq, message);
    // Never skip a gap when a live event overtakes the REST response.
    while (seen.current.has(cursor.current + 1)) cursor.current++;
    setMessages([...seen.current.values()].sort((a, b) => a.seq - b.seq));
  }

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let client: Client | undefined;
    let timer: number | undefined;
    let attempts = 0;
    let activeRoom: Room;
    setError('');

    async function recover() {
      let after = cursor.current;
      while (!signal.aborted) {
        const page: Page = await apiRequest(
          '/api/chat/rooms/' + activeRoom.id + '/messages?afterSeq=' + after + '&limit=50',
          { signal },
        );
        if (signal.aborted) return;
        merge(page.messages);
        if (page.messages.length < 50 || !page.nextCursor || page.nextCursor <= after) break;
        after = page.nextCursor;
      }
    }

    function stop() {
      window.clearTimeout(timer);
      const previous = client;
      client = undefined;
      void previous?.deactivate();
    }

    function retry() {
      stop();
      if (signal.aborted) return;
      if (!navigator.onLine) return setConnection('오프라인');
      setConnection('재연결 중');
      const delay = Math.min(30000, 1000 * 2 ** attempts++);
      timer = window.setTimeout(connect, delay * (0.5 + Math.random() * 0.5));
    }

    function connect() {
      if (signal.aborted || !activeRoom || client || !navigator.onLine) return;
      window.clearTimeout(timer);
      setConnection('재연결 중');
      const url = new URL(buildApiUrl('/ws/chat'), window.location.origin);
      url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
      const socket = new Client({
        brokerURL: url.href,
        connectHeaders: { Authorization: 'Bearer ' + token },
        reconnectDelay: 0,
        connectionTimeout: 10000,
        onWebSocketClose: () => { if (client === socket) retry(); },
        onStompError: () => { if (client === socket) retry(); },
        onConnect: () => {
          if (client !== socket) return;
          socket.subscribe('/topic/chat/rooms/' + activeRoom.id, frame => {
            if (client !== socket) return;
            try {
              const message: Message = JSON.parse(frame.body);
              if (message.roomId === activeRoom.id && Number.isSafeInteger(message.seq)) {
                merge([message]);
              }
            } catch {
              retry();
            }
          });
          // Close the history/subscription race, including on the first connection.
          void recover().then(() => {
            if (client !== socket) return;
            attempts = 0;
            setConnection('연결됨');
          }).catch(() => { if (client === socket) retry(); });
        },
      });
      client = socket;
      socket.activate();
    }

    function offline() {
      stop();
      setConnection('오프라인');
    }

    async function open() {
      if (!Number.isSafeInteger(giftId) || giftId <= 0) {
        setError('유효하지 않은 선물 ID입니다.');
        return;
      }
      try {
        activeRoom = await apiRequest('/api/gifts/' + giftId + '/chat/room', {
          method: 'POST', signal,
        });
        await recover();
        if (signal.aborted) return;
        setRoom(activeRoom);
        window.addEventListener('online', connect);
        window.addEventListener('offline', offline);
        connect();
      } catch (err) {
        if (!signal.aborted) setError(err instanceof ApiError ? err.message : '채팅을 불러오지 못했습니다.');
      }
    }
    void open();
    return () => {
      controller.abort();
      stop();
      window.removeEventListener('online', connect);
      window.removeEventListener('offline', offline);
    };
  }, [giftId, token, reload]);

  const lastReadSeq = cursor.current;
  const readUnsupported = useRef(false);
  useEffect(() => {
    if (!room || lastReadSeq <= (room.lastReadSeq ?? 0) || readUnsupported.current) return;
    const timer = window.setTimeout(() => {
      void apiRequest('/api/chat/rooms/' + room.id + '/read', {
        method: 'PUT', body: JSON.stringify({ lastReadSeq }),
      }).catch(err => {
        if (err instanceof ApiError && err.status === 404) readUnsupported.current = true;
      });
    }, 300);
    return () => window.clearTimeout(timer);
  }, [room, lastReadSeq]);

  async function send(draft: Draft) {
    if (!room) throw new Error('채팅방을 준비하고 있습니다.');
    const message = await apiRequest<Message>('/api/chat/rooms/' + room.id + '/messages', {
      method: 'POST', body: JSON.stringify(draft),
    });
    merge([message]);
  }

  return { messages, connection, room, error, retry: () => setReload(n => n + 1), send };
}
