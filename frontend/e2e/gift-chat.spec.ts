import { test, expect } from '@playwright/test';

test('sign in, open a received gift and chat without page overflow', async ({ page }) => {
  const account = { account: 'recipient', displayName: '수신자 데모', userId: 2, role: 'RECIPIENT' };
  const gift = { id: 7, senderId: 1, recipientId: 2, title: '자정에 열어 봐',
    status: 'SCHEDULED', createdAt: '2026-12-01T09:00:00Z', revealAt: '2099-12-02T00:00:00Z' };
  const message = { id: 1, roomId: 4, seq: 1, senderId: 1, clientMsgId: 'test',
    content: '생일 축하해!', createdAt: gift.createdAt };
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const req = route.request();
    const url = new URL(req.url());
    const data: Record<string, unknown> = {
      '/api/auth/demo-accounts': [account],
      '/api/auth/demo-login': { account, accessToken: 'test' },
      '/api/notifications/unread-count': { count: 0 },
      '/api/sealeds/sent': [],
      '/api/sealeds/received': [gift],
      '/api/sealeds/7': gift,
      '/api/gifts/7/chat/room': { id: 4, giftId: 7, lastSeq: 1 },
      '/api/chat/rooms/4/read': { lastReadSeq: 1, unreadCount: 0 },
      '/api/chat/rooms/4/messages': req.method() === 'POST'
        ? { ...message, ...req.postDataJSON(), seq: 2, senderId: 2 }
        : { messages: url.searchParams.get('afterSeq') === '0' ? [message] : [], nextCursor: 1 },
    };
    if (!(url.pathname in data)) throw new Error(url.pathname);
    await route.fulfill({ json: data[url.pathname] });
  });
  await page.routeWebSocket(/\/ws\/chat$/, socket => {
    socket.onMessage(frame => {
      if (String(frame).startsWith('CONNECT')) {
        socket.send('CONNECTED\nversion:1.2\nheart-beat:0,0\n\n\0');
      }
    });
  });
  await page.goto('/');
  await page.getByRole('button', { name: /수신자 데모/ }).click();
  const nav = page.getByRole('navigation');
  if (page.viewportSize()!.width < 680) {
    const box = (await nav.boundingBox())!;
    expect(box.y + box.height).toBeCloseTo(page.viewportSize()!.height, 0);
  } else {
    const box = (await nav.boundingBox())!;
    expect(box.x + box.width).toBeLessThanOrEqual(220);
  }
  await page.getByRole('tab', { name: '받은 선물' }).click();
  await page.getByText(gift.title).click();
  await page.getByRole('link', { name: '선물 채팅' }).click();
  await expect(page.getByText('연결됨')).toBeVisible();
  await expect(page.getByText(message.content)).toBeVisible();
  const text = '고마워'.repeat(70);
  await page.getByRole('textbox').fill(text);
  await page.getByRole('button', { name: '전송' }).click();
  await expect(page.getByText(text)).toBeVisible();
  await expect(page.getByRole('textbox')).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth &&
    document.documentElement.scrollHeight <= innerHeight)).toBe(true);
});
