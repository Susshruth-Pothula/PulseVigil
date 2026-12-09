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

const MAX_TIMEOUT_MS = 2_147_483_647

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
  const [loading, setLoading] = useState(initial.saved !== null)
  const [sessionExpired, setSessionExpired] = useState(initial.expired)

  const endSession = useCallback((expired: boolean) => {
    sessionStore.clear()
    setSession(null)
    setUser(null)
    setSessionExpired(expired)
  }, [])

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

  useEffect(() => {
    onUnauthorized(() => endSession(true))
    return () => onUnauthorized(null)
  }, [endSession])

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
