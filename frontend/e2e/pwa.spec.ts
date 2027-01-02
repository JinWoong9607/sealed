import { expect, test } from '@playwright/test';

test('installs the shell, opens deep links offline and keeps API responses out of Cache Storage', async ({ page, context }) => {
  await page.route('**/api/auth/demo-accounts', route => route.fulfill({ json: [] }));
  await page.goto('/');
  await expect(page.locator('link[rel="manifest"]')).toHaveCount(1, { timeout: 2000 });
  const manifest = await page.evaluate(async () => {
    const link = document.querySelector<HTMLLinkElement>('link[rel="manifest"]')!;
    return (await fetch(link.href)).json();
  });
  expect(manifest.display).toBe('standalone');
  expect(manifest.icons.map((icon: { sizes: string }) => icon.sizes)).toEqual(expect.arrayContaining(['192x192', '512x512']));
  await page.evaluate(async () => { await navigator.serviceWorker.ready; });
  await page.reload();
  await page.evaluate(async () => { await fetch('/api/auth/demo-accounts'); });
  await context.setOffline(true);
  await page.goto('/gifts/7/chat');
  await expect(page.getByRole('heading', { name: '지금은 오프라인이에요' })).toBeVisible();
  const paths = await page.evaluate(async () => {
    const urls: string[] = [];
    for (const name of await caches.keys()) {
      for (const req of await (await caches.open(name)).keys()) urls.push(new URL(req.url).pathname);
    }
    return urls;
  });
  expect(paths).toContain('/index.html');
  expect(paths.some(path => /^\/(api|ws|gifts)\//.test(path))).toBe(false);
  await context.setOffline(false);
  await expect(page.getByRole('heading', { name: /데모 로그인/ })).toBeVisible();
});

test('offers installation only when the browser provides a prompt', async ({ page }) => {
  await page.route('**/api/auth/demo-accounts', route => route.fulfill({ json: [] }));
  await page.goto('/');
  await expect(page.getByRole('heading', { name: /데모 로그인/ })).toBeVisible();
  const heading = page.getByRole('heading', { name: /데모 로그인/ });
  const top = (await heading.boundingBox())!.y;
  await page.evaluate(() => {
    const event = new Event('beforeinstallprompt', { cancelable: true });
    Object.assign(event, { prompt: async () => { document.title = 'install requested'; } });
    window.dispatchEvent(event);
  });
  const button = page.getByRole('button', { name: 'SEALED 앱 설치' });
  await expect(button).toBeVisible();
  expect(Math.abs((await heading.boundingBox())!.y - top)).toBeLessThan(3);
  await button.click();
  await expect(page).toHaveTitle('install requested');
  await expect(button).toHaveCount(0);
});
