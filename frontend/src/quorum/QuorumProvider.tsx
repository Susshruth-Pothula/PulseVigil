import { useEffect, useMemo, useState, type ReactNode } from 'react'
import { isAbortError } from '../api/client.ts'
import { firstExpiryMs, loadQuorum, type QuorumSnapshot } from '../api/quorum.ts'
import { useLiveMessages } from '../live/context.ts'
import { useRefreshLoop } from '../live/useRefreshLoop.ts'
import { QuorumContext, type QuorumFeed } from './context.ts'

const EXPIRY_MARGIN_MS = 250

export function QuorumProvider({ children }: { children: ReactNode }) {
  const [snapshot, setSnapshot] = useState<QuorumSnapshot | null>(null)
  const [error, setError] = useState<string | null>(null)

  const reload = useRefreshLoop(async (signal) => {
    try {
      const loaded = await loadQuorum(signal)
      if (signal.aborted) return
      setSnapshot(loaded)
      setError(null)
    } catch (err) {
      if (signal.aborted || isAbortError(err)) return
      setError(err instanceof Error ? err.message : 'Something went wrong.')
    }
  }, [])

  useLiveMessages((message) => {
    if (message.type !== 'check.result') reload()
  })

  useEffect(() => {
    const expiry = snapshot && firstExpiryMs(snapshot)
    if (expiry === null) return
    const timer = setTimeout(reload, Math.max(0, expiry) + EXPIRY_MARGIN_MS)
    return () => clearTimeout(timer)
  }, [snapshot, reload])

  const feed = useMemo<QuorumFeed>(
    () => ({ snapshot, error, settled: snapshot !== null || error !== null, reload }),
    [snapshot, error, reload],
  )
  return <QuorumContext.Provider value={feed}>{children}</QuorumContext.Provider>
}
