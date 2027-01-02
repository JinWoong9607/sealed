import './lib/install';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from './app';
import './index.css';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);

// Keep the login shell usable if the optional Korean typeface is unavailable.
void import('@fontsource-variable/noto-sans-kr/index.css').catch(() => {
  // The system font stack remains active when offline.
});
