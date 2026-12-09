import { createContext, useContext } from 'react'
import type { CurrentUser } from '../api/client.ts'

export type AuthState = {
  user: CurrentUser | null
  token: string | null
  loading: boolean
  sessionExpired: boolean
  login: (username: string, password: string) => Promise<void>
  logout: () => void
}

export const AuthContext = createContext<AuthState | null>(null)

export function useAuth(): AuthState {
  const auth = useContext(AuthContext)
  if (!auth) {
    throw new Error('useAuth must be used inside AuthProvider')
  }
  return auth
}
