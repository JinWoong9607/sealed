import { InstallApp } from '@/app/components/InstallApp';
import { useNavigate } from 'react-router-dom';
import { DemoLoginForm } from '@/features/auth';

export function LoginRoute() {
  const navigate = useNavigate();

  return (
    <main className="auth-page">
      <div className="login-stack">
        <DemoLoginForm onSuccess={() => navigate('/gifts', { replace: true })} />
        <div className="login-install"><InstallApp /></div>
      </div>
    </main>
  );
}
