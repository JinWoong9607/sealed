import { AppProvider } from '../provider';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AppRoutes } from '../router';

vi.mock('@/lib/auth', () => ({
  useAuth: () => ({ session: { accessToken: 'jwt', account: { userId: 1 } } }),
  AuthProvider: ({ children }: { children: React.ReactNode }) => children,
  ProtectedRoute: ({ children }: { children: React.ReactNode }) => children,
}));

const events: string[] = [];
const posts: { clientMsgId: string; content: string }[] = [];
let receive: (frame: { body: string }) => void;
let disconnect: () => void;
let status: number;
let historyPage: ReturnType<typeof message>[];
function message(seq: number) {
  return { id: seq, roomId: 4, seq, senderId: 1, clientMsgId: 'id-' + seq,
    content: '메시지 ' + seq, createdAt: '2026-12-01T12:00:00Z' };
}

vi.mock('@stomp/stompjs', () => ({
  Client: class {
    constructor(config: object) { Object.assign(this, config); }
    declare onConnect: () => void;
    declare onWebSocketClose: () => void;
    declare connectHeaders: { Authorization: string };
    activate() {
      events.push(this.connectHeaders.Authorization);
      disconnect = () => this.onWebSocketClose();
      this.onConnect();
    }
    subscribe(topic: string, fn: typeof receive) {
      events.push(topic);
      receive = fn;
      return { unsubscribe() {} };
    }
    async deactivate() {}
  },
}));

beforeEach(() => {
  events.length = posts.length = 0;
  status = 201;
  historyPage = [message(1)];
  vi.stubGlobal('fetch', async (path: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    events.push(method + ' ' + path);
    if (path === '/api/sealeds/7') return Response.json({
      id: 7, senderId: 2, recipientId: 1, title: '선물', status: 'SCHEDULED',
      createdAt: message(1).createdAt, revealAt: message(2).createdAt,
    });
    if (path.includes('/sealeds/')) return Response.json([]);
    if (path.endsWith('/room')) return Response.json({ id: 4, giftId: 7, lastSeq: 1 });
    if (path.includes('/messages?')) {
      const messages = historyPage.splice(0, 50);
      return Response.json({ messages, nextCursor: messages.at(-1)?.seq });
    }
    if (path.endsWith('/messages')) {
      const body = JSON.parse(String(init.body));
      posts.push(body);
      return Response.json(status >= 400 ? {} : { ...message(2), ...body }, { status });
    }
    if (path.endsWith('/read')) {
      events.push(String(init.body));
      return Response.json({}, { status: 404 });
    }
    return Response.json({ unreadCount: 0 });
  });
});

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

async function enter() {
  render(<MemoryRouter initialEntries={['/gifts/7/chat']}><AppProvider><AppRoutes /></AppProvider></MemoryRouter>);
  await screen.findByText('메시지 1');
  await screen.findByText('연결됨');
}

function send() {
  fireEvent.change(screen.getByRole('textbox'), { target: { value: '메시지 2' } });
  fireEvent.click(screen.getByRole('button', { name: '전송' }));
}

it('opens room, loads history, subscribes with JWT and tolerates read 404', async () => {
  await enter();
  expect(events.filter(e => !e.includes('notifications')).slice(0, 4)).toEqual([
    'POST /api/gifts/7/chat/room', 'GET /api/chat/rooms/4/messages?afterSeq=0&limit=50',
    'Bearer jwt', '/topic/chat/rooms/4',
  ]);
  await waitFor(() => expect(events).toContain('{"lastReadSeq":1}'));
  expect(screen.getByText('연결됨')).toBeVisible();
});

it('deduplicates REST and STOMP by seq', async () => {
  await enter();
  send();
  await screen.findByText('메시지 2');
  act(() => receive({ body: JSON.stringify(message(2)) }));
  expect(screen.getAllByText('메시지 2')).toHaveLength(1);
});

it('recovers after the last seq on reconnect and sorts live events', async () => {
  await enter();
  vi.useFakeTimers();
  act(() => disconnect());
  expect(screen.getByText('재연결 중')).toBeVisible();
  historyPage = [message(2)];
  await act(async () => { await vi.advanceTimersByTimeAsync(10000); });
  expect(events.slice(events.lastIndexOf('/topic/chat/rooms/4') + 1))
    .toContain('GET /api/chat/rooms/4/messages?afterSeq=1&limit=50');
  act(() => {
    for (const seq of [4, 3]) receive({ body: JSON.stringify(message(seq)) });
  });
  expect(screen.getAllByText(/^메시지 \d$/).map(el => el.textContent))
    .toEqual(['메시지 1', '메시지 2', '메시지 3', '메시지 4']);
});

it.each([429, 503])('retries HTTP %i with the same UUID', async code => {
  await enter();
  status = code;
  send();
  expect(await screen.findByRole('alert')).toHaveTextContent(String(code));
  status = 200;
  fireEvent.click(screen.getByRole('button', { name: '재시도' }));
  await screen.findByText('메시지 2');
  expect(posts[0].clientMsgId).toMatch(/^[a-f0-9-]{36}$/);
  expect(posts).toEqual([posts[0], posts[0]]);
});

it('opens the chat from gift details', async () => {
  render(<MemoryRouter initialEntries={['/gifts/7']}><AppProvider><AppRoutes /></AppProvider></MemoryRouter>);
  fireEvent.click(await screen.findByRole('link', { name: '선물 채팅' }));
  expect(await screen.findByText('메시지 1')).toBeVisible();
});

it('loads the next page before subscribing', async () => {
  historyPage = Array.from({ length: 51 }, (_, i) => message(i + 1));
  await enter();
  expect(screen.getByText('메시지 51')).toBeVisible();
  expect(events.slice(0, events.indexOf('Bearer jwt')))
    .toContain('GET /api/chat/rooms/4/messages?afterSeq=50&limit=50');
});

it('debounces read updates to the latest contiguous seq', async () => {
  await enter();
  for (const seq of [2, 3, 4]) {
    act(() => receive({ body: JSON.stringify(message(seq)) }));
  }
  await waitFor(() => expect(events).toContain('{"lastReadSeq":4}'));
  expect(events.filter(event => event === 'PUT /api/chat/rooms/4/read')).toHaveLength(1);
});

it('keeps the conversation focused with a single back link and no global menu', async () => {
  await enter();
  expect(screen.queryByRole('navigation')).not.toBeInTheDocument();
  expect(screen.getByRole('link', { name: /선물 상세/ })).toHaveAttribute('href', '/gifts/7');
  expect(screen.getByRole('log')).toHaveClass('chat-log');
});
