import type { ReactNode } from 'react';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { useAuth } from '@/lib/auth';

export function AppLayout({
  children,
  notificationsBadge,
}: {
  children: ReactNode;
  notificationsBadge?: ReactNode;
}) {
  const { session, logout } = useAuth();
  const navigate = useNavigate();

  const handleLogout = () => {
    logout();
    navigate('/login', { replace: true });
  };

  return (
    <div className="app-shell">
      <header className="app-header">
        <div className="app-header__inner">
          <Link to="/gifts" className="brand">
            Sealed
          </Link>
          <nav className="nav-links" aria-label="주요 메뉴">
            <NavLink
              to="/gifts"
              end
              className={({ isActive }) => (isActive ? 'nav-link nav-link--active' : 'nav-link')}
            >
              선물함
            </NavLink>
            <NavLink
              to="/gifts/new"
              className={({ isActive }) => (isActive ? 'nav-link nav-link--active' : 'nav-link')}
            >
              선물 만들기
            </NavLink>
            <NavLink
              to="/notifications"
              className={({ isActive }) => (isActive ? 'nav-link nav-link--active' : 'nav-link')}
            >
              알림{notificationsBadge}
            </NavLink>
          </nav>
          {session && (
            <div className="session-controls">
              <span className="session-badge">
                {session.account.displayName} (#{session.account.userId})
              </span>
              <button type="button" className="btn btn--ghost" onClick={handleLogout}>
                로그아웃
              </button>
            </div>
          )}
        </div>
      </header>
      <main className="app-main">{children}</main>
    </div>
  );
}
