import { describe, expect, it } from 'vitest';
import { buildApiUrl } from '../env';

describe('buildApiUrl', () => {
  it('uses same-origin path when VITE_API_BASE_URL is empty', () => {
    expect(buildApiUrl('/api/sealeds/sent', '')).toBe('/api/sealeds/sent');
    expect(buildApiUrl('api/auth/demo-login', '   ')).toBe('/api/auth/demo-login');
  });

  it('prepends normalized origin when VITE_API_BASE_URL is set', () => {
    expect(buildApiUrl('/api/sealeds/sent', 'https://api.sealed.example/')).toBe(
      'https://api.sealed.example/api/sealeds/sent',
    );
    expect(buildApiUrl('/api/auth/demo-login', 'http://localhost:8080')).toBe(
      'http://localhost:8080/api/auth/demo-login',
    );
  });
});
