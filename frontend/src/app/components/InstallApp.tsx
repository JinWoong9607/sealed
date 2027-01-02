import { useState, useSyncExternalStore } from 'react';
import { Button } from '@/components/ui/Button';
import { getInstallPrompt, requestInstall, subscribeInstall } from '@/lib/install';

export function InstallApp() {
  const prompt = useSyncExternalStore(subscribeInstall, getInstallPrompt);
  const [failed, setFailed] = useState(false);
  if (!import.meta.env.PROD || window.matchMedia('(display-mode: standalone)').matches ||
    ('standalone' in navigator && navigator.standalone)) return null;
  const apple = /iPhone|iPad|iPod/.test(navigator.userAgent) ||
    (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  if (!prompt && !apple && !failed) return null;
  return (
    <aside className="install-app">
      <img src="/sealed-192.png" width="40" height="40" alt="" />
      {prompt ? <Button tone="ghost" onClick={() => void requestInstall().catch(() => setFailed(true))}>
        SEALED 앱 설치
      </Button> : <p>{apple ? 'Safari에서 공유 → 홈 화면에 추가를 선택하세요.' :
        '브라우저 메뉴에서 앱 설치를 다시 시도해 주세요.'}</p>}
    </aside>
  );
}
