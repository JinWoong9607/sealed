import { useEffect, useState, type ReactNode } from 'react';
import { Button } from '@/components/ui/Button';

export function Connectivity({ children }: { children: ReactNode }) {
  const [online, setOnline] = useState(navigator.onLine);
  const [started, setStarted] = useState(navigator.onLine);
  useEffect(() => {
    const sync = () => {
      setOnline(navigator.onLine);
      if (navigator.onLine) setStarted(true);
    };
    window.addEventListener('online', sync);
    window.addEventListener('offline', sync);
    sync();
    return () => {
      window.removeEventListener('online', sync);
      window.removeEventListener('offline', sync);
    };
  }, []);

  if (!started) return (
    <main className="offline-page">
      <img src="/sealed-192.png" width="76" height="76" alt="SEALED" />
      <h1 className="page-title">지금은 오프라인이에요</h1>
      <p>인터넷에 연결되면 선물함을 다시 열 수 있어요.</p>
      <Button onClick={() => window.location.reload()}>다시 시도</Button>
    </main>
  );

  // Keep forms and in-memory authentication mounted during brief outages.
  return <>
    {!online && <div role="status" className="network-note">오프라인 · 인터넷 연결을 확인해 주세요.</div>}
    {children}
  </>;
}
