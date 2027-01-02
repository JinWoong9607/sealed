import { VitePWA } from 'vite-plugin-pwa';
import tailwindcss from '@tailwindcss/vite';
import path from 'node:path';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [
    react(),
    tailwindcss(),
    VitePWA({
      injectRegister: 'script-defer',
      manifest: {
        id: '/',
        name: 'SEALED — 시간을 봉인하는 선물',
        short_name: 'SEALED',
        lang: 'ko',
        start_url: '/',
        scope: '/',
        display: 'standalone',
        theme_color: '#faf9f6',
        background_color: '#faf9f6',
        icons: [
          { src: '/sealed-192.png', sizes: '192x192', type: 'image/png' },
          { src: '/sealed-512.png', sizes: '512x512', type: 'image/png' },
          { src: '/sealed-512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
        ],
      },
      includeAssets: ['sealed-180.png'],
      workbox: {
        globPatterns: ['index.html', 'assets/*.{js,css}', 'sealed-*.png', 'manifest.webmanifest'],
        navigateFallback: '/index.html',
        navigateFallbackDenylist: [/^\/robots\.txt(?:\?|$)/, /^\/(api|ws)(?:[/?]|$)/],
        cleanupOutdatedCaches: true,
      },
    }),
  ],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  server: {
    port: 5173,
    proxy: {
      '/ws/chat': { target: 'ws://localhost:8080', ws: true, changeOrigin: true },
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.{test,spec}.{ts,tsx}'],
    setupFiles: ['./src/testing/setup-tests.ts'],
    globals: true,
    css: true,
  },
});
