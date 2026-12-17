import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { useAuth } from '../auth/context.ts'
import { useSettings } from '../settings/context.ts'
import { LiveContext, type LiveState, type LiveStatus } from './context.ts'
import { parseLiveMessage, type LiveMessage } from './events.ts'
import {
  busyRetryDelay,
  GUEST_TIME_LIMIT_CLOSE,
  LIVE_PATH,
  reconnectDelay,
  TOO_MANY_GUESTS_CLOSE,
  UNAUTHORIZED_CLOSE,
} from './reconnect.ts'

function liveUrl(): string {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  return `${protocol}//${window.location.host}${LIVE_PATH}`
}

export function LiveProvider({ children }: { children: ReactNode }) {
  const { token, loading } = useAuth()
  const settings = useSettings()
  const ready = !loading && !settings.loading
  const authToken = ready ? token : null
  const asGuest = ready && !token && settings.publicRead
  const mode = authToken ? `auth:${authToken}` : asGuest ? 'guest' : null
  const [reported, setReported] = useState<{ mode: string; status: LiveStatus } | null>(null)
  const status: LiveStatus = !mode ? 'off' : reported?.mode === mode ? reported.status : 'connecting'
  const listeners = useRef(new Set<(message: LiveMessage) => void>())

  useEffect(() => {
    if (!mode) return
    const setStatus = (next: LiveStatus) => setReported({ mode, status: next })
    const login = authToken ? { type: 'auth', token: authToken } : { type: 'guest' }
    let stopped = false
    let socket: WebSocket | null = null
    let retryTimer: ReturnType<typeof setTimeout> | undefined
    let attempt = 0

    function emit(message: LiveMessage) {
      for (const listener of listeners.current) {
        try {
          listener(message)
        } catch {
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
      ws.onopen = () => ws.send(JSON.stringify(login))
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
          setStatus('off')
          return
        }
        if (event.code === TOO_MANY_GUESTS_CLOSE) {
          setStatus('busy')
          retryTimer = setTimeout(connect, busyRetryDelay())
          return
        }
        if (event.code === GUEST_TIME_LIMIT_CLOSE) {
          attempt = 0
          retryTimer = setTimeout(connect, reconnectDelay(0))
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
  }, [mode, authToken])

  const subscribe = useCallback((listener: (message: LiveMessage) => void) => {
    listeners.current.add(listener)
    return () => {
      listeners.current.delete(listener)
    }
  }, [])

  const value = useMemo<LiveState>(() => ({ status, subscribe }), [status, subscribe])
  return <LiveContext.Provider value={value}>{children}</LiveContext.Provider>
}
