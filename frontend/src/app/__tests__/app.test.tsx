import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppProvider } from '../provider';
import { AppRoutes } from '../router';

const DEMO_ACCOUNTS = [
  { account: 'sender', userId: 1, role: 'SENDER', displayName: '발신자 데모' },
  { account: 'recipient', userId: 2, role: 'RECIPIENT', displayName: '수신자 데모' },
];

const SENT_GIFTS = [
  {
    id: 101,
    senderId: 1,
    recipientId: 2,
    title: '생일 축하 봉인 선물',
    createdAt: '2026-12-28T00:00:00Z',
    revealAt: '2099-01-01T00:00:00Z',
    status: 'PAYMENT_PENDING',
  },
  {
    id: 102,
    senderId: 1,
    recipientId: 2,
    title: '예약 완료 선물',
    createdAt: '2026-12-28T00:05:00Z',
    revealAt: '2099-01-02T00:00:00Z',
    status: 'SCHEDULED',
  },
];

const RECEIVED_GIFTS = [
  {
    id: 201,
    senderId: 2,
    recipientId: 1,
    title: '받은 공개 선물',
    createdAt: '2026-12-27T00:00:00Z',
    revealAt: '2026-12-27T12:00:00Z',
    status: 'REVEALED',
  },
];

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderApp(initialPath = '/login') {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <AppProvider>
        <AppRoutes />
      </AppProvider>
    </MemoryRouter>,
  );
}

describe('Sealed Demo SPA', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.localStorage.clear();
    window.sessionStorage.clear();
  });

  it('logs in with predefined demo account, keeps JWT in memory only, and loads sent/received gift lists', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/auth/demo-accounts') {
        return jsonResponse(DEMO_ACCOUNTS);
      }
      if (url === '/api/auth/demo-login' && init?.method === 'POST') {
        expect(JSON.parse(String(init.body))).toEqual({ account: 'sender' });
        return jsonResponse({
          accessToken: 'jwt-sender-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          account: DEMO_ACCOUNTS[0],
        });
      }
      if (url === '/api/notifications/unread-count') {
        return jsonResponse({ count: 0 });
      }
      if (url === '/api/sealeds/sent') {
        expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer jwt-sender-token');
        return jsonResponse(SENT_GIFTS);
      }
      if (url === '/api/sealeds/received') {
        expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer jwt-sender-token');
        return jsonResponse(RECEIVED_GIFTS);
      }
      throw new Error(`Unexpected request: ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderApp('/login');

    const senderBtn = await screen.findByRole('button', { name: /발신자 데모/ });
    await user.click(senderBtn);

    expect(await screen.findByText('생일 축하 봉인 선물')).toBeInTheDocument();
    expect(screen.getByText('결제 대기')).toBeInTheDocument();
    expect(screen.getByText('예약 완료')).toBeInTheDocument();

    // JWT must stay in memory only, never persisted to Web Storage.
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);

    await user.click(screen.getByRole('tab', { name: '보낸 선물' }));
    await user.keyboard('{ArrowRight}');
    expect(await screen.findByText('받은 공개 선물')).toBeInTheDocument();
    expect(screen.getByText('공개됨')).toBeInTheDocument();
  });

  it('clears in-memory session and redirects to login on 401 response', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/auth/demo-accounts') {
        return jsonResponse(DEMO_ACCOUNTS);
      }
      if (url === '/api/auth/demo-login' && init?.method === 'POST') {
        return jsonResponse({
          accessToken: 'expired-jwt',
          tokenType: 'Bearer',
          expiresIn: 900,
          account: DEMO_ACCOUNTS[0],
        });
      }
      if (url === '/api/notifications/unread-count') {
        return jsonResponse({ count: 0 });
      }
      if (url === '/api/sealeds/sent') {
        return jsonResponse({ status: 401, code: 'UNAUTHORIZED' }, 401);
      }
      throw new Error(`Unexpected request: ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderApp('/login');

    await user.click(await screen.findByRole('button', { name: /발신자 데모/ }));

    expect(await screen.findByText(/세션이 만료되었거나 인증에 실패했습니다/)).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /발신자 데모/ })).toBeInTheDocument();
  });

  it('creates a gift with Idempotency-Key UUID and reuses the same key on retry', async () => {
    const capturedKeys: string[] = [];
    let attempt = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/auth/demo-accounts') {
        return jsonResponse(DEMO_ACCOUNTS);
      }
      if (url === '/api/auth/demo-login' && init?.method === 'POST') {
        return jsonResponse({
          accessToken: 'jwt-sender-token',
          tokenType: 'Bearer',
          expiresIn: 900,
          account: DEMO_ACCOUNTS[0],
        });
      }
      if (url === '/api/notifications/unread-count') {
        return jsonResponse({ count: 0 });
      }
      if (url === '/api/sealeds/sent') {
        return jsonResponse([]);
      }
      if (url === '/api/sealeds' && init?.method === 'POST') {
        const headers = new Headers(init.headers);
        capturedKeys.push(headers.get('Idempotency-Key') ?? '');
        attempt += 1;
        if (attempt === 1) {
          return jsonResponse({ status: 500, detail: '일시적 오류' }, 500);
        }
        const payload = JSON.parse(String(init.body));
        expect(payload.recipientId).toBe(2);
        expect(payload.title).toBe('새해 편지');
        expect(payload.content).toBe('새해 복 많이 받으세요');
        expect(payload.revealAt).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{3})?Z$/);
        return jsonResponse(
          {
            id: 501,
            senderId: 1,
            recipientId: 2,
            title: payload.title,
            createdAt: '2026-12-28T01:00:00Z',
            revealAt: payload.revealAt,
            status: 'PAYMENT_PENDING',
            content: payload.content,
          },
          201,
        );
      }
      throw new Error(`Unexpected request: ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderApp('/login');

    await user.click(await screen.findByRole('button', { name: /발신자 데모/ }));
    const nav = await screen.findByRole('navigation', { name: '주요 메뉴' });
    await user.click(within(nav).getByRole('link', { name: '선물 만들기' }));

    await user.clear(await screen.findByLabelText('수신자 ID'));
    await user.type(screen.getByLabelText('수신자 ID'), '2');
    await user.type(screen.getByLabelText('제목'), '   ');
    await user.type(screen.getByLabelText('본문'), '내용');
    await user.click(screen.getByRole('button', { name: '선물 생성' }));
    expect(await screen.findByText('제목을 입력하세요.')).toBeInTheDocument();
    expect(capturedKeys).toHaveLength(0);
    await user.clear(screen.getByLabelText('제목'));
    await user.clear(screen.getByLabelText('본문'));
    await user.type(screen.getByLabelText('제목'), '새해 편지');
    await user.type(screen.getByLabelText('본문'), '새해 복 많이 받으세요');
    await user.clear(screen.getByLabelText('공개 시각'));
    await user.type(screen.getByLabelText('공개 시각'), '2099-01-01T12:00');

    const submitBtn = screen.getByRole('button', { name: '선물 생성' });
    await user.click(submitBtn);
    expect(await screen.findByText(/일시적 오류/)).toBeInTheDocument();

    await user.click(submitBtn);
    await waitFor(() => {
      expect(screen.getByText(/선물 #501/)).toBeInTheDocument();
    });

    expect(capturedKeys).toHaveLength(2);
    expect(capturedKeys[0]).toMatch(/^[0-9a-f-]{36}$/i);
    expect(capturedKeys[1]).toBe(capturedKeys[0]);
  });
});
