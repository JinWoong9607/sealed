import { useState, type ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from '@/lib/auth';

function SessionQueries({ children }: { children: ReactNode }) {
  const [client] = useState(() => new QueryClient({
    defaultOptions: { queries: { retry: false } },
  }));
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

function SessionScope({ children }: { children: ReactNode }) {
  const { session } = useAuth();
  return <SessionQueries key={session?.account.userId ?? 'guest'}>{children}</SessionQueries>;
}

export function AppProvider({ children }: { children: ReactNode }) {
  return <AuthProvider><SessionScope>{children}</SessionScope></AuthProvider>;
}
