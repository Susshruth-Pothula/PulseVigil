import type { MonitorQuorum, QuorumPage, RegionVote, VoteState } from '../api/quorum.ts'

export const REGIONS = ['eu-central', 'us-east', 'ap-south']
export const QUORUM_URL = 'GET /api/quorum?after=0&limit=100'
export const EVALUATED_AT = '2026-11-28T12:00:30Z'

function vote(region: string, state: VoteState): RegionVote {
  const status = state === 'UP' || state === 'DOWN' ? state : null
  return {
    region,
    state,
    checkedAt: state === 'NO_DATA' ? null : '2026-11-28T12:00:00Z',
    status,
    responseTimeMs: status === null ? null : 40,
    statusCode: null,
    error: null,
  }
}

export function quorum(
  monitorId: number,
  states: VoteState[] = ['UP', 'UP', 'UP'],
  overrides: Partial<MonitorQuorum> = {},
): MonitorQuorum {
  const upRegions = states.filter((state) => state === 'UP').length
  const downRegions = states.filter((state) => state === 'DOWN').length
  const requiredRegions = Math.floor(states.length / 2) + 1
  const verdict = downRegions >= requiredRegions ? 'DOWN' : upRegions >= requiredRegions ? 'UP' : 'UNKNOWN'
  return {
    monitorId,
    windowMs: 125_000,
    verdict,
    upRegions,
    downRegions,
    requiredRegions,
    votes: states.map((state, i) => vote(REGIONS[i] ?? `region-${i + 1}`, state)),
    situation: verdict === 'DOWN' ? 'DOWN_INCIDENT_PENDING' : verdict === 'UP' ? 'UP' : 'NOT_ENOUGH_DATA',
    incident: null,
    inMaintenance: false,
    canReopenUntil: null,
    ...overrides,
  }
}

export function quorumPage(monitors: MonitorQuorum[], overrides: Partial<QuorumPage> = {}): QuorumPage {
  return {
    evaluatedAt: EVALUATED_AT,
    regions: REGIONS,
    evaluationIntervalMs: 10_000,
    monitors,
    nextAfter: null,
    ...overrides,
  }
}
