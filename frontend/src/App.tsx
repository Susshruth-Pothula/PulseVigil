import { Navigate, Route, Routes } from 'react-router'
import './App.css'
import { AuthProvider } from './auth/AuthProvider.tsx'
import { RequireAdmin } from './auth/RequireAdmin.tsx'
import { RequireAuth } from './auth/RequireAuth.tsx'
import { LiveProvider } from './live/LiveProvider.tsx'
import { AppLayout } from './layout/AppLayout.tsx'
import { EditMonitorPage } from './pages/EditMonitorPage.tsx'
import { IncidentsPage } from './pages/IncidentsPage.tsx'
import { LoginPage } from './pages/LoginPage.tsx'
import { MonitorDetailPage } from './pages/MonitorDetailPage.tsx'
import { MonitorsPage } from './pages/MonitorsPage.tsx'
import { NewMonitorPage } from './pages/NewMonitorPage.tsx'
import { StatusPage } from './pages/StatusPage.tsx'

function App() {
  return (
    <AuthProvider>
      <LiveProvider>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/status" element={<StatusPage />} />
          <Route
            element={
              <RequireAuth>
                <AppLayout />
              </RequireAuth>
            }
          >
            <Route index element={<MonitorsPage />} />
            <Route
              path="monitors/new"
              element={
                <RequireAdmin>
                  <NewMonitorPage />
                </RequireAdmin>
              }
            />
            <Route path="monitors/:id" element={<MonitorDetailPage />} />
            <Route path="incidents" element={<IncidentsPage />} />
            <Route
              path="monitors/:id/edit"
              element={
                <RequireAdmin>
                  <EditMonitorPage />
                </RequireAdmin>
              }
            />
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </LiveProvider>
    </AuthProvider>
  )
}

export default App
