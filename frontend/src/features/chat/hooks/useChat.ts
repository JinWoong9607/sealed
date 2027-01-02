import { useEffect, useRef, useState } from 'react';
import { ApiError } from '@/types/api';
import { getPage, openRoom, postMessage, updateRead } from '../api/chat';
import { subscribe } from '../api/subscribe';
import type { Connection, Draft, Room } from '../types';
import { useChatMessages } from './useChatMessages';

export function useChat(giftId: number, token: string) {
  const { messages, cursor, merge } = useChatMessages();
  const [connection, setConnection] = useState<Connection>('오프라인');
  const [room, setRoom] = useState<Room>();
  const [error, setError] = useState('');
  const [reload, setReload] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    let activeRoom: Room;
    setError('');

    async function recover() {
      let after = cursor.current;
      while (!signal.aborted) {
        const page = await getPage(activeRoom.id, after, signal);
        if (signal.aborted) return;
        merge(page.messages);
        if (page.messages.length < 50 || !page.nextCursor || page.nextCursor <= after) break;
        after = page.nextCursor;
      }
    }

    async function open() {
      if (!Number.isSafeInteger(giftId) || giftId <= 0) {
        setError('유효하지 않은 선물 ID입니다.');
        return;
      }
      try {
        activeRoom = await openRoom(giftId, signal);
        await recover();
        if (signal.aborted) return;
        setRoom(activeRoom);
        subscribe(activeRoom, token, signal, setConnection, merge, recover);
      } catch (err) {
        if (!signal.aborted) setError(err instanceof ApiError ? err.message : '채팅을 불러오지 못했습니다.');
      }
    }
    void open();
    return () => {
      controller.abort();
    };
  }, [giftId, token, reload]);

  const lastReadSeq = cursor.current;
  const readUnsupported = useRef(false);
  useEffect(() => {
    if (!room || lastReadSeq <= (room.lastReadSeq ?? 0) || readUnsupported.current) return;
    const timer = window.setTimeout(() => {
      void updateRead(room.id, lastReadSeq).catch(err => {
        if (err instanceof ApiError && err.status === 404) readUnsupported.current = true;
      });
    }, 300);
    return () => window.clearTimeout(timer);
  }, [room, lastReadSeq]);

  async function send(draft: Draft) {
    if (!room) throw new Error('채팅방을 준비하고 있습니다.');
    const message = await postMessage(room.id, draft);
    merge([message]);
  }

  return { messages, connection, room, error, retry: () => setReload(n => n + 1), send };
}
