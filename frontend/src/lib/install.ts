type InstallPrompt = Event & { prompt(): Promise<unknown> };
let prompt: InstallPrompt | null = null;
const listeners = new Set<() => void>();

function update(next: InstallPrompt | null) {
  prompt = next;
  listeners.forEach(listener => listener());
}

if (import.meta.env.PROD) {
  window.addEventListener('beforeinstallprompt', event => {
    event.preventDefault();
    update(event as InstallPrompt);
  });
  window.addEventListener('appinstalled', () => update(null));
}

export const getInstallPrompt = () => prompt;
export function subscribeInstall(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export async function requestInstall() {
  const current = prompt;
  update(null);
  await current?.prompt();
}
