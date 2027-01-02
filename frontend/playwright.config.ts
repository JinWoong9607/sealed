import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  outputDir: './node_modules/.tmp/playwright',
  use: {
    baseURL: 'http://127.0.0.1:5191',
    channel: process.env.PLAYWRIGHT_CHANNEL,
  },
  projects: [
    { name: 'mobile', use: { viewport: { width: 375, height: 700 } } },
    { name: 'desktop', use: { viewport: { width: 1280, height: 800 } } },
  ],
  webServer: {
    command: 'npm run preview -- --host 127.0.0.1 --port 5191 --strictPort',
    url: 'http://127.0.0.1:5191',
  },
});
