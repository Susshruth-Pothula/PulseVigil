import { createContext, useContext } from 'react'
import type { CurrentUser } from '../api/client.ts'

export type AuthState = {
  user: CurrentUser | null
  // the current login token, for the live connection (API requests read it from the session store)
  token: string | null
  // true while a saved session is being checked on page load
  loading: boolean
  // set when the last session ended because it expired, so the login page can say so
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
