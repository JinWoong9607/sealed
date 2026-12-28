export const env = {
  API_BASE_URL: (import.meta.env.VITE_API_BASE_URL ?? '').trim(),
};

export function buildApiUrl(path: string, baseUrl: string = env.API_BASE_URL): string {
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  const normalizedBase = baseUrl.trim().replace(/\/+$/, '');
  return normalizedBase ? `${normalizedBase}${normalizedPath}` : normalizedPath;
}
