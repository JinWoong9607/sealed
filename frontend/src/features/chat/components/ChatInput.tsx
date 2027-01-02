import { useRef, useState } from 'react';
import { ApiError } from '@/types/api';
import type { Draft } from '../types';

export function ChatInput({ send }: { send: (draft: Draft) => Promise<void> }) {
  const [content, setContent] = useState('');
  const [sending, setSending] = useState(false);
  const [failure, setFailure] = useState('');
  const pending = useRef<string | null>(null);
  async function submit() {
    if (sending || !content.trim()) return;
    pending.current ??= crypto.randomUUID();
    setSending(true);
    setFailure('');
    try {
      await send({ content: content.trim(), clientMsgId: pending.current });
      pending.current = null;
      setContent('');
    } catch (err) {
      const code = err instanceof ApiError ? err.status : 0;
      if (code === 429) setFailure('전송 요청이 많습니다. 잠시 후 다시 시도해 주세요. (429)');
      else if (code === 503) setFailure('서버가 혼잡합니다. 잠시 후 다시 시도해 주세요. (503)');
      else setFailure('메시지를 보내지 못했습니다. 다시 시도해 주세요.');
    } finally {
      setSending(false);
    }
  }

  return (
    <footer className="chat-footer">
      {failure && <div role="alert" className="alert alert--error">{failure}</div>}
      <form className="chat-form" onSubmit={event => { event.preventDefault(); void submit(); }}>
        <input aria-label="메시지" placeholder="메시지를 입력하세요" value={content}
          onKeyDown={event => { if (event.key === 'Enter' && event.nativeEvent.isComposing) event.preventDefault(); }}
          readOnly={sending} onChange={event => {
            pending.current = null;
            setFailure('');
            setContent(event.target.value);
          }} />
        <button aria-label={sending ? '전송 중' : failure ? '재시도' : '전송'} disabled={sending || !content.trim()}>
          {failure ? '재시도' : <svg width="21" height="21" fill="none" stroke="currentColor"
            strokeWidth="2.2" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 20V4M5 11l7-7 7 7"/></svg>}
        </button>
      </form>
    </footer>
  );
}
