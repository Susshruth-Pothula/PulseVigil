import type { ReactNode } from 'react'
import { Navigate } from 'react-router'
import { useAuth } from './context.ts'

export function RequireAdmin({ children }: { children: ReactNode }) {
  const { user } = useAuth()
  if (!user?.roles.includes('ADMIN')) {
    return <Navigate to="/" replace />
  }
  return children
}
