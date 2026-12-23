import type { MonitorQuorum, QuorumSituation, QuorumSnapshot } from '../api/quorum.ts'
import { formatClock } from '../incidents/format.ts'

export type QuorumStatus = 'down' | 'up' | 'paused' | 'pending'

const STATUS: Record<QuorumSituation, QuorumStatus> = {
  UP: 'up',
  UP_RESOLVE_PENDING: 'up',
  INCIDENT_OPEN: 'down',
  DOWN_INCIDENT_PENDING: 'down',
  DOWN_REOPEN_PENDING: 'down',
  DOWN_SUPPRESSED_BY_MAINTENANCE: 'down',
  NOT_ENOUGH_DATA: 'pending',
  PAUSED: 'paused',
}

export function quorumStatus(quorum: MonitorQuorum): QuorumStatus {
  return STATUS[quorum.situation]
}

export type Verdict = { tone: 'quiet' | 'split' | 'down'; text: string; detail: string | null }

function regionsIn(quorum: MonitorQuorum, wanted: (state: string) => boolean): string {
  return quorum.votes
    .filter((vote) => wanted(vote.state))
    .map((vote) => vote.region)
    .join(', ')
}

function undecided(quorum: MonitorQuorum): Verdict {
  const total = quorum.votes.length
  const reporting = quorum.upRegions + quorum.downRegions
  return reporting === total && total > 0
    ? { tone: 'split', text: 'No majority', detail: `${quorum.upRegions} up, ${quorum.downRegions} down` }
    : { tone: 'quiet', text: 'Not enough data', detail: `${reporting} of ${total} regions reporting` }
}

function up(quorum: MonitorQuorum): Verdict {
  const total = quorum.votes.length
  const silent = regionsIn(quorum, (state) => state === 'STALE' || state === 'NO_DATA')
  if (quorum.downRegions > 0) {
    const failing = `${regionsIn(quorum, (state) => state === 'DOWN')}, below quorum`
    return {
      tone: 'split',
      text: `${quorum.downRegions} of ${total} failing`,
      detail: silent ? `${failing}. ${silent} not reporting` : failing,
    }
  }
  return {
    tone: 'quiet',
    text: `${quorum.upRegions} of ${total} up`,
    detail: silent ? `${silent} not reporting` : null,
  }
}

export function verdictOf(quorum: MonitorQuorum, now = Date.now()): Verdict {
  const incident = quorum.incident ? `incident #${quorum.incident.id}` : 'incident'
  const down = (detail: string): Verdict => ({
    tone: 'down',
    text: `${quorum.downRegions} of ${quorum.votes.length} down`,
    detail,
  })
  switch (quorum.situation) {
    case 'INCIDENT_OPEN': {
      const since = quorum.incident ? ` since ${formatClock(quorum.incident.startedAt, now)}` : ''
      const detail = `${incident} open${since}`
      return quorum.verdict === 'DOWN' ? down(detail) : { ...undecided(quorum), tone: 'down', detail }
    }
    case 'DOWN_INCIDENT_PENDING':
      return down('incident opens at the next check')
    case 'DOWN_REOPEN_PENDING':
      return down(`${incident} reopens at the next check`)
    case 'DOWN_SUPPRESSED_BY_MAINTENANCE':
      return down('in maintenance, no incident')
    case 'UP_RESOLVE_PENDING':
      return { ...up(quorum), detail: `${incident} resolves at the next check` }
    case 'UP':
      return up(quorum)
    case 'PAUSED':
      return { tone: 'quiet', text: 'Paused', detail: null }
    case 'NOT_ENOUGH_DATA':
      return undecided(quorum)
  }
}

export type Overview = Record<QuorumStatus, number> & {
  total: number
  openIncidents: number
  oldestOpenSince: string | null
}

export function overviewOf(snapshot: QuorumSnapshot): Overview {
  const overview: Overview = { down: 0, up: 0, paused: 0, pending: 0, total: 0, openIncidents: 0, oldestOpenSince: null }
  for (const quorum of snapshot.monitors.values()) {
    overview.total += 1
    overview[quorumStatus(quorum)] += 1
    if (quorum.incident?.open) {
      overview.openIncidents += 1
      const { startedAt } = quorum.incident
      if (overview.oldestOpenSince === null || Date.parse(startedAt) < Date.parse(overview.oldestOpenSince)) {
        overview.oldestOpenSince = startedAt
      }
    }
  }
  return overview
}

export function listOf(names: string[]): string {
  return names.length < 2 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`
}

export function majorityOf(regionCount: number): number {
  return Math.floor(regionCount / 2) + 1
}

export function ruleText(regions: string[]): string {
  if (regions.length === 0) return 'No regions are set up to check monitors.'
  const from = `Each monitor is checked from ${listOf(regions)}.`
  if (regions.length === 1) return `${from} It counts as down when it fails there.`
  if (regions.length === 2) return `${from} It counts as down only when both agree.`
  return `${from} It counts as down only when ${majorityOf(regions.length)} of the ${regions.length} agree.`
}
