import { useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { AuthedLayout } from '@/app/components/AuthedLayout';
import { useChat } from '@/features/chat/useChat';
import { useAuth } from '@/lib/auth';
import { ApiError } from '@/types/api';
import '@/features/chat/chat.css';

export function ChatRoute() {
  const { giftId } = useParams();
  const { session } = useAuth();
  if (!session) return null;
  return (
    <AuthedLayout>
      <Chat key={giftId} giftId={Number(giftId)} token={session.accessToken}
        viewer={session.account.userId} />
    </AuthedLayout>
  );
}

function Chat({ giftId, token, viewer }: { giftId: number; token: string; viewer: number }) {
  const { messages, connection, room, error, retry, send } = useChat(giftId, token);
  const [content, setContent] = useState('');
  const [sending, setSending] = useState(false);
  const [failure, setFailure] = useState('');
  const pending = useRef<string | null>(null);
  const log = useRef<HTMLDivElement>(null);
  const follow = useRef(true);

  useEffect(() => {
    const el = log.current;
    if (el && follow.current) el.scrollTop = el.scrollHeight;
  }, [messages, room]);

  async function submit() {
    if (sending || !content.trim()) return;
    pending.current ??= crypto.randomUUID();
    setSending(true);
    setFailure('');
    try {
      await send({ content: content.trim(), clientMsgId: pending.current });
      pending.current = null;
      follow.current = true;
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
    <div className="chat stack">
      <div className="page-header">
        <h1 className="page-title">선물 채팅</h1>
        <Link className="btn btn--ghost" to={'/gifts/' + giftId}>선물 상세</Link>
      </div>
      {error ? (
        <div role="alert" className="alert alert--error">
          {error} <button className="btn btn--ghost" onClick={retry}>다시 불러오기</button>
        </div>
      ) : !room ? <p className="muted">채팅을 불러오는 중...</p> : (
        <section className="card stack">
          <div role="status">
            <span className={'badge badge--' + (connection === '연결됨' ? 'revealed' :
              connection === '오프라인' ? 'canceled' : 'pending')}>{connection}</span>
          </div>
          <div role="log" aria-label="대화 내역" className="chat-log" ref={log}
            onScroll={({ currentTarget: el }) => {
              follow.current = el.scrollHeight - el.scrollTop - el.clientHeight < 48;
            }}>
            {!messages.length && <p className="muted">첫 메시지를 보내 보세요.</p>}
            {messages.map(message => (
              <div className="chat-line" data-mine={message.senderId === viewer} key={message.seq}>
                <small className="muted">
                  {message.senderId === viewer ? '나' : '상대방'} · {' '}
                  <time dateTime={message.createdAt}>
                    {new Date(message.createdAt).toLocaleString('ko-KR', {
                      month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit',
                    })}
                  </time>
                </small>
                <p>{message.content}</p>
              </div>
            ))}
          </div>
          {failure && <div role="alert" className="alert alert--error">{failure}</div>}
          <form className="chat-form" onSubmit={event => { event.preventDefault(); void submit(); }}>
            <input aria-label="메시지" placeholder="메시지를 입력하세요" value={content}
              readOnly={sending} onChange={event => {
                pending.current = null;
                setFailure('');
                setContent(event.target.value);
              }} />
            <button className="btn btn--primary" disabled={sending || !content.trim()}>
              {sending ? '전송 중' : failure ? '재시도' : '전송'}
            </button>
          </form>
        </section>
      )}
    </div>
  );
}
