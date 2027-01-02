import { InstallApp } from '@/app/components/InstallApp';
import { useNavigate } from 'react-router-dom';
import { DemoLoginForm } from '@/features/auth';

export function LoginRoute() {
  const navigate = useNavigate();

  return (
    <div className="auth-page">
      <div className="login-stack">
        <DemoLoginForm onSuccess={() => navigate('/gifts', { replace: true })} />
        <InstallApp />
      </div>
    </div>
  );
}
