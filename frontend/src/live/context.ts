import { createContext, useContext, useEffect, useRef } from 'react'
import type { LiveMessage } from './events.ts'

export type LiveStatus = 'connecting' | 'live' | 'reconnecting' | 'busy' | 'off'

export type LiveState = {
  status: LiveStatus
  subscribe: (listener: (message: LiveMessage) => void) => () => void
}

const OFFLINE: LiveState = { status: 'off', subscribe: () => () => {} }

export const LiveContext = createContext<LiveState>(OFFLINE)

export function useLive(): LiveState {
  return useContext(LiveContext)
}

export function useLiveMessages(listener: (message: LiveMessage) => void) {
  const { subscribe } = useLive()
  const latest = useRef(listener)
  useEffect(() => {
    latest.current = listener
  })
  useEffect(() => subscribe((message) => latest.current(message)), [subscribe])
}
