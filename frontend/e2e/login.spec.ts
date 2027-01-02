import { expect, test } from '@playwright/test';

test('login provides a main landmark and stable account slots', async ({ page }) => {
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/auth/demo-accounts', async route => {
    await gate;
    await route.fulfill({ json: [
      { userId: 1, account: 'sender', displayName: '발신자 데모', role: 'SENDER' },
      { userId: 2, account: 'recipient', displayName: '수신자 데모', role: 'RECIPIENT' },
    ] });
  });
  await page.goto('/login');
  const heading = page.getByRole('heading', { name: /데모 로그인/ });
  await expect(heading).toBeVisible();
  const top = (await heading.boundingBox())!.y;
  release();
  await expect(page.getByRole('main')).toHaveCount(1);
  await expect(page.getByRole('button', { name: /입장/ })).toHaveCount(2);
  expect(Math.abs((await heading.boundingBox())!.y - top)).toBeLessThan(3);
});

test('login sends metadata and defers worker registration', async ({ page }) => {
  await page.goto('/login');
  await expect(page.locator('meta[name="description"]')).toHaveAttribute('content', /선물/);
  await expect(page.locator('script[src="/registerSW.js"]')).toHaveJSProperty('defer', true);
});

test('robots is plain text even under service worker control', async ({ page }) => {
  await page.goto('/login');
  await page.evaluate(async () => { await navigator.serviceWorker.ready; });
  const response = await page.goto('/robots.txt');
  expect(response?.headers()['content-type']).toContain('text/plain');
  expect(await response?.text()).toContain('User-agent: *');
});
