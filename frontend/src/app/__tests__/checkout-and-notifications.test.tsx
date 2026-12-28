import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppProvider } from '../provider';
import { AppRoutes } from '../router';

const DEMO_ACCOUNTS = [
  { account: 'sender', userId: 1, role: 'SENDER', displayName: '발신자 데모' },
  { account: 'recipient', userId: 2, role: 'RECIPIENT', displayName: '수신자 데모' },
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

describe('Checkout, Cancel/Refund, Reveal, and Notifications E2E flows', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.localStorage.clear();
    window.sessionStorage.clear();
  });

  it('completes sender payment, cancels before reveal, shows REFUND_PENDING -> REFUNDED and timeline', async () => {
    let giftStatus: 'PAYMENT_PENDING' | 'SCHEDULED' | 'CANCELED' = 'PAYMENT_PENDING';
    let paymentStatus: 'PAID' | 'REFUND_PENDING' | 'REFUNDED' = 'PAID';
    let lookupCalls = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/auth/demo-accounts') return jsonResponse(DEMO_ACCOUNTS);
      if (url === '/api/auth/demo-login' && init?.method === 'POST') {
        return jsonResponse({
          accessToken: 'jwt-sender',
          tokenType: 'Bearer',
          expiresIn: 900,
          account: DEMO_ACCOUNTS[0],
        });
      }
      if (url === '/api/notifications/unread-count') return jsonResponse({ count: 0 });
      if (url === '/api/sealeds/sent') {
        return jsonResponse([
          {
            id: 301,
            senderId: 1,
            recipientId: 2,
            title: '취소 테스트 선물',
            createdAt: '2026-12-28T00:00:00Z',
            revealAt: '2099-01-01T00:00:00Z',
            status: giftStatus,
          },
        ]);
      }
      if (url === '/api/sealeds/301' && (!init?.method || init.method === 'GET')) {
        return jsonResponse({
          id: 301,
          senderId: 1,
          recipientId: 2,
          title: '취소 테스트 선물',
          createdAt: '2026-12-28T00:00:00Z',
          revealAt: '2099-01-01T00:00:00Z',
          status: giftStatus,
          content: '비밀 메시지 본문',
        });
      }
      if (url === '/api/sealeds/301/payment-queue' && init?.method === 'POST') {
        return jsonResponse({ status: 'ADMITTED', rank: null, token: 'tok-301' });
      }
      if (url === '/api/sealeds/301/payments' && init?.method === 'POST') {
        giftStatus = 'SCHEDULED';
        paymentStatus = 'PAID';
        return jsonResponse({ id: 'pay-301', giftId: 301, amount: 700, status: paymentStatus });
      }
      if (url === '/api/sealeds/301/cancel' && init?.method === 'POST') {
        giftStatus = 'CANCELED';
        paymentStatus = 'REFUND_PENDING';
        return new Response(null, { status: 204 });
      }
      if (url.startsWith('/api/sealeds/301/payments/') && init?.method === 'GET') {
        lookupCalls += 1;
        if (lookupCalls >= 2) paymentStatus = 'REFUNDED';
        return jsonResponse({ id: 'pay-301', giftId: 301, amount: 700, status: paymentStatus });
      }
      throw new Error(`Unexpected request: ${init?.method ?? 'GET'} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderApp('/login');

    await user.click(await screen.findByRole('button', { name: /발신자 데모/ }));
    await user.click(await screen.findByRole('link', { name: /취소 테스트 선물/ }));

    expect(await screen.findByText('비밀 메시지 본문')).toBeInTheDocument();
    expect(screen.getByText('선물 타임라인')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    await user.click(await screen.findByRole('button', { name: '입장권으로 결제하기' }));
    expect(await screen.findByText('결제 완료')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '선물 취소' }));
    expect(await screen.findByText('환불 대기')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '결제·환불 상태 다시 조회' }));
    expect(await screen.findByText('환불 완료')).toBeInTheDocument();
  });

  it('locks content for recipient before reveal and reveals content after reveal, plus reads notifications', async () => {
    let unreadCount = 1;
    let readAt: string | null = null;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/auth/demo-accounts') return jsonResponse(DEMO_ACCOUNTS);
      if (url === '/api/auth/demo-login' && init?.method === 'POST') {
        return jsonResponse({
          accessToken: 'jwt-recipient',
          tokenType: 'Bearer',
          expiresIn: 900,
          account: DEMO_ACCOUNTS[1],
        });
      }
      if (url === '/api/notifications/unread-count') return jsonResponse({ count: unreadCount });
      if (url === '/api/notifications') {
        return jsonResponse([
          {
            id: 10,
            giftId: 402,
            notificationType: 'GIFT_REVEALED',
            createdAt: '2026-12-28T01:00:00Z',
            readAt,
          },
        ]);
      }
      if (url === '/api/notifications/10/read' && init?.method === 'PATCH') {
        unreadCount = 0;
        readAt = '2026-12-28T01:05:00Z';
        return new Response(null, { status: 204 });
      }
      if (url === '/api/sealeds/sent') return jsonResponse([]);
      if (url === '/api/sealeds/received') {
        return jsonResponse([
          {
            id: 401,
            senderId: 1,
            recipientId: 2,
            title: '아직 잠긴 선물',
            createdAt: '2026-12-28T00:00:00Z',
            revealAt: '2099-01-01T00:00:00Z',
            status: 'SCHEDULED',
          },
          {
            id: 402,
            senderId: 1,
            recipientId: 2,
            title: '공개된 선물',
            createdAt: '2026-12-27T00:00:00Z',
            revealAt: '2026-12-27T12:00:00Z',
            status: 'REVEALED',
          },
        ]);
      }
      if (url === '/api/sealeds/401') {
        return jsonResponse({
          id: 401,
          senderId: 1,
          recipientId: 2,
          title: '아직 잠긴 선물',
          createdAt: '2026-12-28T00:00:00Z',
          revealAt: '2099-01-01T00:00:00Z',
          status: 'SCHEDULED',
        });
      }
      if (url === '/api/sealeds/402') {
        return jsonResponse({
          id: 402,
          senderId: 1,
          recipientId: 2,
          title: '공개된 선물',
          createdAt: '2026-12-27T00:00:00Z',
          revealAt: '2026-12-27T12:00:00Z',
          status: 'REVEALED',
          content: '드디어 공개된 편지입니다!',
        });
      }
      throw new Error(`Unexpected request: ${init?.method ?? 'GET'} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    renderApp('/login');

    await user.click(await screen.findByRole('button', { name: /수신자 데모/ }));
    await user.click(await screen.findByRole('tab', { name: '받은 선물' }));
    await user.click(await screen.findByRole('link', { name: /아직 잠긴 선물/ }));

    expect(await screen.findByText(/공개 시각 전까지 본문이 잠겨 있습니다/)).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: /알림/ }));
    expect(await screen.findByText(/안 읽은 알림 1건/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '읽음 처리' }));
    expect(await screen.findByText(/안 읽은 알림 0건/)).toBeInTheDocument();

    await user.click(screen.getByRole('link', { name: /선물 #402 확인/ }));
    expect(await screen.findByText('드디어 공개된 편지입니다!')).toBeInTheDocument();
  });
});
