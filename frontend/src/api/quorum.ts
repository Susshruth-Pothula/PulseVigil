import { apiFetch } from './client.ts'

export type VoteState = 'UP' | 'DOWN' | 'STALE' | 'NO_DATA'
export type QuorumVerdict = 'UP' | 'DOWN' | 'UNKNOWN'
export type QuorumSituation =
  | 'UP'
  | 'NOT_ENOUGH_DATA'
  | 'DOWN_INCIDENT_PENDING'
  | 'DOWN_REOPEN_PENDING'
  | 'DOWN_SUPPRESSED_BY_MAINTENANCE'
  | 'INCIDENT_OPEN'
  | 'UP_RESOLVE_PENDING'
  | 'PAUSED'

export type RegionVote = {
  region: string
  state: VoteState
  checkedAt: string | null
  status: 'UP' | 'DOWN' | null
  responseTimeMs: number | null
  statusCode: number | null
  error: string | null
}

export type IncidentRef = { id: number; startedAt: string; resolvedAt: string | null; open: boolean }

export type MonitorQuorum = {
  monitorId: number
  windowMs: number
  verdict: QuorumVerdict
  upRegions: number
  downRegions: number
  requiredRegions: number
  votes: RegionVote[]
  situation: QuorumSituation
  incident: IncidentRef | null
  inMaintenance: boolean
  canReopenUntil: string | null
}

export type QuorumPage = {
  evaluatedAt: string
  regions: string[]
  evaluationIntervalMs: number
  monitors: MonitorQuorum[]
  nextAfter: number | null
}

export type EvaluatedQuorum = MonitorQuorum & { evaluatedAt: string }
export type QuorumSnapshot = { regions: string[]; monitors: Map<number, EvaluatedQuorum> }

export const QUORUM_PAGE_SIZE = 100

export async function loadQuorum(signal?: AbortSignal): Promise<QuorumSnapshot> {
  const monitors = new Map<number, EvaluatedQuorum>()
  let regions: string[] = []
  let after: number | null = 0
  while (after !== null) {
    const page: QuorumPage = await apiFetch<QuorumPage>(`/api/quorum?after=${after}&limit=${QUORUM_PAGE_SIZE}`, { signal })
    regions = page.regions
    for (const monitor of page.monitors) {
      monitors.set(monitor.monitorId, { ...monitor, evaluatedAt: page.evaluatedAt })
    }
    if (page.nextAfter !== null && page.nextAfter <= after) {
      throw new Error('The server sent the same page of the quorum twice.')
    }
    after = page.nextAfter
  }
  return { regions, monitors }
}

export function firstExpiryMs({ monitors }: QuorumSnapshot): number | null {
  let first: number | null = null
  for (const { votes, windowMs, evaluatedAt, situation } of monitors.values()) {
    if (situation === 'PAUSED') continue
    for (const { state, checkedAt } of votes) {
      if ((state !== 'UP' && state !== 'DOWN') || checkedAt === null) continue
      const left = Date.parse(checkedAt) + windowMs - Date.parse(evaluatedAt)
      if (first === null || left < first) first = left
    }
  }
  return first
}
