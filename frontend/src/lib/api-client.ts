import { buildApiUrl } from '@/config/env';
import { ApiError, type ProblemDetail } from '@/types/api';

interface ApiAuthBridge {
  getToken: () => string | null;
  onUnauthorized: () => void;
}

let authBridge: ApiAuthBridge = {
  getToken: () => null,
  onUnauthorized: () => {},
};

export function configureApiAuth(bridge: ApiAuthBridge): void {
  authBridge = bridge;
}

export interface ApiRequestOptions extends RequestInit {
  auth?: boolean;
}

export async function apiRequest<T>(path: string, options: ApiRequestOptions = {}): Promise<T> {
  const { auth = true, headers: rawHeaders, ...init } = options;
  const headers = new Headers(rawHeaders);

  if (init.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  if (auth) {
    const token = authBridge.getToken();
    if (token) {
      headers.set('Authorization', `Bearer ${token}`);
    }
  }

  const response = await fetch(buildApiUrl(path), {
    ...init,
    headers,
  });

  if (response.status === 401 && auth) {
    authBridge.onUnauthorized();
  }

  if (!response.ok) {
    let problem: ProblemDetail | undefined;
    try {
      problem = (await response.json()) as ProblemDetail;
    } catch {
      problem = undefined;
    }
    const message =
      problem?.detail || problem?.title || `요청 처리에 실패했습니다 (HTTP ${response.status})`;
    throw new ApiError(response.status, message, problem?.code, problem);
  }

  if (response.status === 204) {
    return undefined as T;
  }

  return (await response.json()) as T;
}
