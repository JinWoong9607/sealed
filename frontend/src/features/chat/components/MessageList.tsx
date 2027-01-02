import { Fragment, useLayoutEffect, useRef } from 'react';
import type { Message } from '../types';

const day = new Intl.DateTimeFormat('ko-KR', { year: 'numeric', month: 'long', day: 'numeric' });
const clock = new Intl.DateTimeFormat('ko-KR', { hour: 'numeric', minute: '2-digit' });

export function MessageList({ messages, viewer }: { messages: Message[]; viewer: number }) {
  const log = useRef<HTMLDivElement>(null);
  const follow = useRef(true);
  const lastSeq = useRef(0);
  useLayoutEffect(() => {
    const el = log.current;
    const last = messages.at(-1);
    const sent = last && last.seq > lastSeq.current && last.senderId === viewer;
    if (el && (follow.current || sent)) el.scrollTop = el.scrollHeight;
    lastSeq.current = last?.seq ?? 0;
  }, [messages, viewer]);

  return (
    <div role="log" aria-label="대화 내역" className="chat-log" ref={log}
      onScroll={({ currentTarget: el }) => {
        follow.current = el.scrollHeight - el.scrollTop - el.clientHeight < 48;
      }}>
      {!messages.length && <p className="chat-day">첫 메시지를 보내 보세요.</p>}
      {messages.map((message, index) => {
        const date = new Date(message.createdAt);
        const prev = messages[index - 1];
        const next = messages[index + 1];
        const newDay = !prev || day.format(date) !== day.format(new Date(prev.createdAt));
        const mine = message.senderId === viewer;
        const grouped = (other?: Message) => other?.senderId === message.senderId &&
          Math.floor(Date.parse(other.createdAt) / 60000) === Math.floor(+date / 60000);
        return (
          <Fragment key={message.seq}>
            {newDay && <div className="chat-day">{day.format(date)}</div>}
            <div className="chat-line" data-mine={mine} data-grouped={grouped(prev)}>
              <p><span className="sr-only">{mine ? '나' : '상대방'}</span><span>{message.content}</span></p>
              {!grouped(next) && <time dateTime={message.createdAt}>{clock.format(date)}</time>}
            </div>
          </Fragment>
        );
      })}
    </div>
  );
}
