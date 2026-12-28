import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ProtectedRoute, useAuth } from '@/lib/auth';
import { CreateGiftRoute } from './routes/app/create-gift';
import { GiftsRoute } from './routes/app/gifts';
import { LoginRoute } from './routes/auth/login';

export function AppRoutes() {
  const { session } = useAuth();

  return (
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
      <Route path="*" element={<Navigate to={session ? '/gifts' : '/login'} replace />} />
    </Routes>
  );
}

export function AppRouter() {
  return (
    <BrowserRouter>
      <AppRoutes />
    </BrowserRouter>
  );
}
