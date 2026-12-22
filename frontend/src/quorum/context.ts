import { createContext, useContext } from 'react'
import type { QuorumSnapshot } from '../api/quorum.ts'

export type QuorumFeed = {
  snapshot: QuorumSnapshot | null
  error: string | null
  settled: boolean
  reload: () => void
}

export const QuorumContext = createContext<QuorumFeed | null>(null)

export function useQuorum(): QuorumFeed {
  const feed = useContext(QuorumContext)
  if (!feed) {
    throw new Error('useQuorum must be used inside QuorumProvider')
  }
  return feed
}
