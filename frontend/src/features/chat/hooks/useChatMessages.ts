import { useRef, useState } from 'react';
import type { Message } from '../types';

export function useChatMessages() {
  const [messages, setMessages] = useState<Message[]>([]);
  const cursor = useRef(0);
  const seen = useRef(new Map<number, Message>());

  function merge(batch: Message[]) {
    if (!batch.length) return;
    for (const message of batch) seen.current.set(message.seq, message);
    // Never skip a gap when a live event overtakes the REST response.
    while (seen.current.has(cursor.current + 1)) cursor.current++;
    setMessages([...seen.current.values()].sort((a, b) => a.seq - b.seq));
  }

  return { messages, cursor, merge };
}
