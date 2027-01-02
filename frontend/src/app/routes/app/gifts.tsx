import { InstallApp } from '@/app/components/InstallApp';
import { Link } from 'react-router-dom';
import { AuthedLayout } from '@/app/components/AuthedLayout';
import { GiftList } from '@/features/gifts';

export function GiftsRoute() {
  return (
    <AuthedLayout>
      <div className="page-header">
        <div>
          <h1 className="page-title">선물함</h1>
          <p className="page-subtitle">보낸 선물과 받은 선물의 예약·공개 상태를 확인합니다.</p>
        </div>
        <Link to="/gifts/new" className="btn btn--primary">
          선물 만들기
        </Link>
      </div>
      <GiftList />
      <InstallApp />
    </AuthedLayout>
  );
}
