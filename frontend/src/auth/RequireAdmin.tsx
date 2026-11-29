import type { ReactNode } from 'react'
import { Navigate } from 'react-router'
import { useAuth } from './context.ts'

// For admin-only pages. Viewers go back to the list; the backend refuses their changes anyway.
export function RequireAdmin({ children }: { children: ReactNode }) {
  const { user } = useAuth()
  if (!user?.roles.includes('ADMIN')) {
    return <Navigate to="/" replace />
  }
  return children
}
