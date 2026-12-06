import { createContext, useContext, useEffect, useRef } from 'react'
import type { LiveMessage } from './events.ts'

// connecting: first try for this login. live: logged in and receiving events.
// reconnecting: lost the connection, trying again. off: logged out, or the backend refused the token.
export type LiveStatus = 'connecting' | 'live' | 'reconnecting' | 'off'

export type LiveState = {
  status: LiveStatus
  subscribe: (listener: (message: LiveMessage) => void) => () => void
}

// Without a provider nothing is live, and pages simply keep polling.
const OFFLINE: LiveState = { status: 'off', subscribe: () => () => {} }

export const LiveContext = createContext<LiveState>(OFFLINE)

export function useLive(): LiveState {
  return useContext(LiveContext)
}

// Calls `listener` for every live message while the component is mounted. The latest listener
// is always used, so it can read the component's current state without resubscribing.
export function useLiveMessages(listener: (message: LiveMessage) => void) {
  const { subscribe } = useLive()
  const latest = useRef(listener)
  useEffect(() => {
    latest.current = listener
  })
  useEffect(() => subscribe((message) => latest.current(message)), [subscribe])
}
