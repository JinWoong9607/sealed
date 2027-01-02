import { lazy, Suspense } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ProtectedRoute, useAuth } from '@/lib/auth';
import { LoginRoute } from './routes/auth/login';

const GiftsRoute = lazy(() => import('./routes/app/gifts').then(m => ({ default: m.GiftsRoute })));
const GiftDetailRoute = lazy(() => import('./routes/app/gift-detail').then(m => ({ default: m.GiftDetailRoute })));
const NotificationsRoute = lazy(() => import('./routes/app/notifications').then(m => ({ default: m.NotificationsRoute })));
const ChatRoute = lazy(() => import('./routes/app/chat').then(m => ({ default: m.ChatRoute })));
const CreateGiftRoute = lazy(() => import('./routes/app/create-gift').then(m => ({ default: m.CreateGiftRoute })));

export function AppRoutes() {
  const { session } = useAuth();

  return (
    <Suspense fallback={<p role="status">불러오는 중...</p>}>
      <Routes>
        <Route path="/login" element={session ? <Navigate to="/gifts" replace /> : <LoginRoute />} />
        <Route
          path="/gifts"
          element={
            <ProtectedRoute>
              <GiftsRoute />
            </ProtectedRoute>
          }
        />
        <Route
          path="/gifts/new"
          element={
            <ProtectedRoute>
              <CreateGiftRoute />
            </ProtectedRoute>
          }
        />
        <Route
          path="/gifts/:giftId"
          element={
            <ProtectedRoute>
              <GiftDetailRoute />
            </ProtectedRoute>
          }
        />
        <Route
          path="/gifts/:giftId/chat"
          element={
            <ProtectedRoute>
              <ChatRoute />
            </ProtectedRoute>
          }
        />
        <Route
          path="/notifications"
          element={
            <ProtectedRoute>
              <NotificationsRoute />
            </ProtectedRoute>
          }
        />
        <Route path="*" element={<Navigate to={session ? '/gifts' : '/login'} replace />} />
      </Routes>
    </Suspense>
  );
}

export function AppRouter() {
  return (
    <BrowserRouter>
      <AppRoutes />
    </BrowserRouter>
  );
}
