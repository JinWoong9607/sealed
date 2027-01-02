import { Client } from '@stomp/stompjs';
import { buildApiUrl } from '@/config/env';
import type { Room, Message, Connection } from '../types';

export function subscribe(activeRoom: Room, token: string, signal: AbortSignal,
  setConnection: (state: Connection) => void, merge: (batch: Message[]) => void,
  recover: () => Promise<void>) {
  let client: Client | undefined;
  let timer: number | undefined;
  let attempts = 0;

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

  window.addEventListener('online', connect, { signal });
  window.addEventListener('offline', offline, { signal });
  signal.addEventListener('abort', stop, { once: true });
  connect();
}
