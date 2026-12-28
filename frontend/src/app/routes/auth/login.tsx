import { useNavigate } from 'react-router-dom';
import { DemoLoginForm } from '@/features/auth';

export function LoginRoute() {
  const navigate = useNavigate();

  return (
    <div className="auth-page">
      <DemoLoginForm onSuccess={() => navigate('/gifts', { replace: true })} />
    </div>
  );
}
