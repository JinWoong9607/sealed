import { Link, useParams } from 'react-router-dom';
import { useAuth } from '@/lib/auth';
import { ChatRoom } from '@/features/chat';

export function ChatRoute() {
  const { giftId } = useParams();
  const { session } = useAuth();
  if (!session) return null;
  return (
    <ChatRoom key={giftId} giftId={Number(giftId)} token={session.accessToken}
      viewer={session.account.userId}
      back={<Link to={'/gifts/' + giftId} aria-label="선물 상세로 돌아가기">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true">
          <path d="m15 5-7 7 7 7" />
        </svg>
      </Link>} />
  );
}
