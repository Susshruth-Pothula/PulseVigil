import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router'
import { useSettings } from '../settings/context.ts'
import { useAuth } from './context.ts'

export function RequireViewer({ children }: { children: ReactNode }) {
  const { user, loading } = useAuth()
  const settings = useSettings()
  const location = useLocation()

  if (loading || settings.loading) {
    return <p className="loading">Loading...</p>
  }
  if (!user && !settings.publicRead) {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  }
  return children
}
