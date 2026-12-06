import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { useAuth } from '../auth/context.ts'
import { LiveContext, type LiveState, type LiveStatus } from './context.ts'
import { parseLiveMessage, type LiveMessage } from './events.ts'
import { LIVE_PATH, reconnectDelay, UNAUTHORIZED_CLOSE } from './reconnect.ts'

function liveUrl(): string {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  return `${protocol}//${window.location.host}${LIVE_PATH}`
}

// One live connection per tab while someone is logged in. A new token (logging in again) starts
// over with a fresh connection; logging out closes it and cancels any planned reconnect.
export function LiveProvider({ children }: { children: ReactNode }) {
  const { token } = useAuth()
  // the status is kept together with the token it belongs to: a new login starts at "connecting"
  // without anything having to reset it, and nothing from an older token can show up
  const [reported, setReported] = useState<{ token: string; status: LiveStatus } | null>(null)
  const status: LiveStatus = !token ? 'off' : reported?.token === token ? reported.status : 'connecting'
  const listeners = useRef(new Set<(message: LiveMessage) => void>())

  useEffect(() => {
    if (!token) return
    const setStatus = (next: LiveStatus) => setReported({ token, status: next })
    // Everything below belongs to this token only. Cleanup sets `stopped`, so a socket or timer
    // left over from it can never reconnect or change the status after logout or another login.
    let stopped = false
    let socket: WebSocket | null = null
    let retryTimer: ReturnType<typeof setTimeout> | undefined
    let attempt = 0

    function emit(message: LiveMessage) {
      for (const listener of listeners.current) {
        try {
          listener(message)
        } catch {
          // one page's mistake shouldn't stop the others from hearing about it
        }
      }
    }

    function retryLater() {
      setStatus('reconnecting')
      retryTimer = setTimeout(connect, reconnectDelay(attempt))
      attempt += 1
    }

    function connect() {
      if (stopped) return
      let ws: WebSocket
      try {
        ws = new WebSocket(liveUrl())
      } catch {
        retryLater()
        return
      }
      socket = ws
      // the token goes in the first message, never in the URL
      ws.onopen = () => ws.send(JSON.stringify({ type: 'auth', token }))
      ws.onmessage = (event: MessageEvent) => {
        if (stopped || socket !== ws) return
        const message = parseLiveMessage(event.data)
        if (!message) return
        if (message.type === 'ready') {
          attempt = 0
          setStatus('live')
        }
        emit(message)
      }
      ws.onclose = (event: CloseEvent) => {
        if (stopped || socket !== ws) return
        socket = null
        if (event.code === UNAUTHORIZED_CLOSE) {
          // trying again with the same token would only be refused again. The session's own
          // expiry (or the next 401 from the API) logs out, and the next login connects anew.
          setStatus('off')
          return
        }
        retryLater()
      }
    }

    connect()
    return () => {
      stopped = true
      clearTimeout(retryTimer)
      if (socket) {
        socket.onopen = null
        socket.onmessage = null
        socket.onclose = null
        socket.close(1000)
        socket = null
      }
    }
  }, [token])

  const subscribe = useCallback((listener: (message: LiveMessage) => void) => {
    listeners.current.add(listener)
    return () => {
      listeners.current.delete(listener)
    }
  }, [])

  const value = useMemo<LiveState>(() => ({ status, subscribe }), [status, subscribe])
  return <LiveContext.Provider value={value}>{children}</LiveContext.Provider>
}
