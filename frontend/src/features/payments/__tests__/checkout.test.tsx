import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { configureApiAuth } from '@/lib/api-client';
import { PaymentCheckoutPanel } from '../components/PaymentCheckoutPanel';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('PaymentCheckoutPanel', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    window.localStorage.clear();
    window.sessionStorage.clear();
    configureApiAuth({
      getToken: () => 'jwt-sender-token',
      onUnauthorized: () => {},
    });
  });

  it('joins queue, displays server rank and elapsed time while polling, pays with in-memory admission token, and allows leaving', async () => {
    let pollCount = 0;
    const paidHeaders: { admissionToken: string | null; idempotencyKey: string | null } = {
      admissionToken: null,
      idempotencyKey: null,
    };

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'POST') {
        return jsonResponse({ status: 'WAITING', rank: 4, token: null });
      }
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'GET') {
        pollCount += 1;
        if (pollCount === 1) {
          return jsonResponse({ status: 'WAITING', rank: 2, token: null });
        }
        return jsonResponse({ status: 'ADMITTED', rank: null, token: 'admit-token-abc' });
      }
      if (url === '/api/sealeds/101/payments' && init?.method === 'POST') {
        const headers = new Headers(init.headers);
        paidHeaders.admissionToken = headers.get('Admission-Token');
        paidHeaders.idempotencyKey = headers.get('Idempotency-Key');
        return jsonResponse({ id: 'pay-1', giftId: 101, amount: 700, status: 'PAID' });
      }
      throw new Error(`Unexpected request: ${init?.method} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const onPaymentChange = vi.fn();
    const user = userEvent.setup();
    render(
      <PaymentCheckoutPanel
        giftId={101}
        giftStatus="PAYMENT_PENDING"
        pollIntervalMs={15}
        lookupIntervalMs={15}
        onPaymentChange={onPaymentChange}
      />,
    );

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));

    expect(await screen.findByText(/대기 순번: 4번/)).toBeInTheDocument();
    expect(screen.getByText(/경과 시간:/)).toBeInTheDocument();

    const payBtn = await screen.findByRole('button', { name: '입장권으로 결제하기' });
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);

    await user.click(payBtn);

    expect(await screen.findByText('결제 완료')).toBeInTheDocument();
    expect(paidHeaders.admissionToken).toBe('admit-token-abc');
    expect(paidHeaders.idempotencyKey).toMatch(/^[0-9a-f-]{36}$/i);
    expect(onPaymentChange).toHaveBeenCalledWith(
      expect.objectContaining({ status: 'PAID' }),
      paidHeaders.idempotencyKey,
    );
  });

  it('allows leaving the queue via DELETE and distinguishes 429 bounded retry from 503 unavailable', async () => {
    let joinAttempts = 0;
    let leftCalled = false;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'POST') {
        joinAttempts += 1;
        if (joinAttempts <= 3) {
          return jsonResponse({ status: 429, code: 'QUEUE_FULL', detail: '정원 초과' }, 429);
        }
        if (joinAttempts === 4) {
          return jsonResponse({ status: 503, code: 'QUEUE_UNAVAILABLE', detail: '일시 장애' }, 503);
        }
        return jsonResponse({ status: 'WAITING', rank: 3, token: null });
      }
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'DELETE') {
        leftCalled = true;
        return new Response(null, { status: 204 });
      }
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'GET') {
        return jsonResponse({ status: 'WAITING', rank: 3, token: null });
      }
      throw new Error(`Unexpected request: ${init?.method} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    const { rerender } = render(
      <PaymentCheckoutPanel
        giftId={101}
        giftStatus="PAYMENT_PENDING"
        pollIntervalMs={500}
        maxQueueFullRetries={2}
      />,
    );

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    expect(await screen.findByText(/정원이 가득 찼습니다 \(429\)/)).toBeInTheDocument();

    const retryBtn = screen.getByRole('button', { name: /다시 진입 시도/ });
    await user.click(retryBtn);
    expect(await screen.findByText(/재시도 1\/2/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /다시 진입 시도/ }));
    expect(await screen.findByText(/자동·연속 재시도 한도\(2회\)에 도달했습니다/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /다시 진입 시도/ })).toBeDisabled();

    // Separate instance to verify 503 vs leave
    rerender(
      <PaymentCheckoutPanel
        key="second"
        giftId={101}
        giftStatus="PAYMENT_PENDING"
        pollIntervalMs={500}
      />,
    );

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    expect(await screen.findByText(/일시적으로 이용할 수 없습니다 \(503\)/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    expect(await screen.findByText(/대기 순번: 3번/)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '대기열 이탈' }));
    await waitFor(() => expect(leftCalled).toBe(true));
    expect(screen.getByRole('button', { name: '결제 대기열 진입' })).toBeInTheDocument();
  });

  it('recovers UNKNOWN payment using the same Idempotency-Key with bounded lookups without minting a new key', async () => {
    let submittedKey = '';
    const lookupKeys: string[] = [];

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'POST') {
        return jsonResponse({ status: 'ADMITTED', rank: null, token: 'admit-unknown-1' });
      }
      if (url === '/api/sealeds/101/payments' && init?.method === 'POST') {
        submittedKey = new Headers(init.headers).get('Idempotency-Key') ?? '';
        return jsonResponse({ id: 'pay-u1', giftId: 101, amount: 700, status: 'UNKNOWN' });
      }
      if (url.startsWith('/api/sealeds/101/payments/') && init?.method === 'GET') {
        const key = url.split('/').pop() ?? '';
        lookupKeys.push(key);
        if (lookupKeys.length < 2) {
          return jsonResponse({ id: 'pay-u1', giftId: 101, amount: 700, status: 'PROCESSING' });
        }
        return jsonResponse({ id: 'pay-u1', giftId: 101, amount: 700, status: 'PAID' });
      }
      throw new Error(`Unexpected request: ${init?.method} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(
      <PaymentCheckoutPanel
        giftId={101}
        giftStatus="PAYMENT_PENDING"
        lookupIntervalMs={15}
        maxLookupAttempts={3}
      />,
    );

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    await user.click(await screen.findByRole('button', { name: '입장권으로 결제하기' }));

    expect(await screen.findByText('결제 완료')).toBeInTheDocument();
    expect(submittedKey).toMatch(/^[0-9a-f-]{36}$/i);
    expect(lookupKeys).toEqual([submittedKey, submittedKey]);
  });

  it('recovers lost payment response (network error) with the same Idempotency-Key without minting a new key', async () => {
    let submittedKey = '';
    const lookupKeys: string[] = [];

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'POST') {
        return jsonResponse({ status: 'ADMITTED', rank: null, token: 'admit-lost-1' });
      }
      if (url === '/api/sealeds/101/payments' && init?.method === 'POST') {
        submittedKey = new Headers(init.headers).get('Idempotency-Key') ?? '';
        throw new TypeError('Failed to fetch');
      }
      if (url.startsWith('/api/sealeds/101/payments/') && init?.method === 'GET') {
        lookupKeys.push(url.split('/').pop() ?? '');
        return jsonResponse({ id: 'pay-lost-1', giftId: 101, amount: 700, status: 'PAID' });
      }
      throw new Error(`Unexpected request: ${init?.method} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(
      <PaymentCheckoutPanel
        giftId={101}
        giftStatus="PAYMENT_PENDING"
        lookupIntervalMs={15}
        maxLookupAttempts={3}
      />,
    );

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    await user.click(await screen.findByRole('button', { name: '입장권으로 결제하기' }));

    expect(await screen.findByText('결제 완료')).toBeInTheDocument();
    expect(submittedKey).toMatch(/^[0-9a-f-]{36}$/i);
    expect(lookupKeys).toEqual([submittedKey]);
  });

  it('mints a new Idempotency-Key only on explicit retry after FAILED and distinguishes 403/409 errors', async () => {
    const keys: string[] = [];
    let payAttempt = 0;

    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/sealeds/101/payment-queue' && init?.method === 'POST') {
        return jsonResponse({
          status: 'ADMITTED',
          rank: null,
          token: `admit-token-${keys.length + 1}`,
        });
      }
      if (url === '/api/sealeds/101/payments' && init?.method === 'POST') {
        payAttempt += 1;
        keys.push(new Headers(init.headers).get('Idempotency-Key') ?? '');
        if (payAttempt === 1) {
          return jsonResponse({ id: 'pay-f1', giftId: 101, amount: 700, status: 'FAILED' });
        }
        if (payAttempt === 2) {
          return jsonResponse({ status: 403, code: 'ADMISSION_REQUIRED' }, 403);
        }
        return jsonResponse({ status: 409, code: 'PAYMENT_CONFLICT' }, 409);
      }
      throw new Error(`Unexpected request: ${init?.method} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(<PaymentCheckoutPanel giftId={101} giftStatus="PAYMENT_PENDING" />);

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    await user.click(await screen.findByRole('button', { name: '입장권으로 결제하기' }));
    expect(await screen.findByText('결제 실패')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '새 키로 재결제 (대기열 재입장)' }));
    await user.click(await screen.findByRole('button', { name: '입장권으로 결제하기' }));
    expect(await screen.findByText(/입장권이 유효하지 않거나 만료되었습니다 \(403\)/)).toBeInTheDocument();
    expect(keys[1]).not.toBe(keys[0]);

    await user.click(screen.getByRole('button', { name: '결제 대기열 진입' }));
    await user.click(await screen.findByRole('button', { name: '입장권으로 결제하기' }));
    expect(await screen.findByText(/결제할 수 없는 상태이거나 중복 요청 충돌입니다 \(409\)/)).toBeInTheDocument();
  });
});
