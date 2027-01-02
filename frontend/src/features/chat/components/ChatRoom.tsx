import type { ReactNode } from 'react';
import { GiftBoxIcon } from '@/components/icons/SealIcons';
import { Button } from '@/components/ui/Button';
import { useChat } from '../hooks/useChat';
import { ChatInput } from './ChatInput';
import { MessageList } from './MessageList';
import '../chat.css';

type Props = { giftId: number; viewer: number; token: string; back: ReactNode };

export function ChatRoom({ giftId, token, viewer, back }: Props) {
  const { messages, connection, room, error, retry, send } = useChat(giftId, token);
  return (
    <main className="chat">
      <header className="chat-header">
        {back}
        <span className="chat-icon"><GiftBoxIcon size={23} /></span>
        <div>
          <h1>선물 채팅</h1>
          <span className="chat-status" role="status" data-state={connection}>{connection}</span>
        </div>
        <span className="chat-id">선물 #{giftId}</span>
      </header>
      {error ? (
        <div role="alert" className="alert alert--error">
          {error} <Button tone="ghost" onClick={retry}>다시 불러오기</Button>
        </div>
      ) : !room ? <p className="chat-day">채팅을 불러오는 중...</p> : (
        <>
          <MessageList messages={messages} viewer={viewer} />
          <ChatInput send={send} />
        </>
      )}
    </main>
  );
}
