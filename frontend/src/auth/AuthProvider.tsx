import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import {
  fetchCurrentUser,
  isExpired,
  NetworkError,
  onUnauthorized,
  requestLogin,
  sessionStore,
  type CurrentUser,
  type Session,
} from '../api/client.ts'
import { AuthContext, type AuthState } from './context.ts'

// setTimeout can't wait longer than about 24.8 days
const MAX_TIMEOUT_MS = 2_147_483_647

// A session saved before a page refresh, read once when the app starts.
function readSavedSession(): { saved: Session | null; expired: boolean } {
  const saved = sessionStore.get()
  if (saved && isExpired(saved)) {
    return { saved: null, expired: true }
  }
  return { saved, expired: false }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [initial] = useState(readSavedSession)
  const [session, setSession] = useState<Session | null>(null)
  const [user, setUser] = useState<CurrentUser | null>(null)
  // only wait if there's a saved session to check
  const [loading, setLoading] = useState(initial.saved !== null)
  const [sessionExpired, setSessionExpired] = useState(initial.expired)

  const endSession = useCallback((expired: boolean) => {
    sessionStore.clear()
    setSession(null)
    setUser(null)
    setSessionExpired(expired)
  }, [])

  // If a saved session is still within its expiry time, check it with the backend and load the account.
  useEffect(() => {
    let cancelled = false
    const saved = initial.saved
    if (!saved) {
      if (initial.expired) {
        sessionStore.clear()
      }
      return
    }
    fetchCurrentUser(saved.token)
      .then((current) => {
        if (!cancelled) {
          setSession(saved)
          setUser(current)
        }
      })
      .catch(() => {
        if (!cancelled) {
          endSession(true)
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoading(false)
        }
      })
    return () => {
      cancelled = true
    }
  }, [initial, endSession])

  // Any API request that gets a 401 with our token ends the session.
  useEffect(() => {
    onUnauthorized(() => endSession(true))
    return () => onUnauthorized(null)
  }, [endSession])

  // Also log out on our own when the token's expiry time passes, even if the tab is idle.
  useEffect(() => {
    if (!session) {
      return
    }
    const msLeft = Date.parse(session.expiresAt) - Date.now()
    const timer = setTimeout(() => endSession(true), Math.max(0, Math.min(msLeft, MAX_TIMEOUT_MS)))
    return () => clearTimeout(timer)
  }, [session, endSession])

  const login = useCallback(
    async (username: string, password: string) => {
      const newSession = await requestLogin(username, password)
      let current: CurrentUser
      try {
        current = await fetchCurrentUser(newSession.token)
      } catch (error) {
        // Don't leave a token behind for an account we couldn't load.
        endSession(false)
        if (error instanceof NetworkError) {
          throw error
        }
        throw new Error("You logged in, but your account couldn't be loaded. Try again.", { cause: error })
      }
      sessionStore.set(newSession)
      setSession(newSession)
      setUser(current)
      setSessionExpired(false)
    },
    [endSession],
  )

  const logout = useCallback(() => endSession(false), [endSession])

  const value = useMemo<AuthState>(
    () => ({ user, token: session?.token ?? null, loading, sessionExpired, login, logout }),
    [user, session, loading, sessionExpired, login, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
