import { AuthedLayout } from '@/app/components/AuthedLayout';
import { CreateGiftForm } from '@/features/gifts/components/CreateGiftForm';
import { useAuth } from '@/lib/auth';

export function CreateGiftRoute() {
  const { session } = useAuth();
  const defaultRecipientId = session?.account.userId === 1 ? 2 : 1;

  return (
    <AuthedLayout>
      <div className="page-header">
        <div>
          <h1 className="page-title">선물 생성</h1>
          <p className="page-subtitle">
            수신자·제목·본문·공개 시각을 입력해 봉인 선물을 예약합니다.
          </p>
        </div>
      </div>
      <CreateGiftForm defaultRecipientId={defaultRecipientId} />
    </AuthedLayout>
  );
}
