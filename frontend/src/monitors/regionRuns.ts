import type { RegionCheckResult } from '../api/monitors.ts'
import type { MonitorQuorum } from '../api/quorum.ts'

export type RunStart = 'exact' | 'at-least' | 'after-gap'
export type Run = { status: 'UP' | 'DOWN'; since: string; checks: number; start: RunStart }

function timeOf(result: { checkedAt: string }): number {
  return Date.parse(result.checkedAt)
}

export function withVotes(results: RegionCheckResult[], votes: MonitorQuorum['votes']): RegionCheckResult[] {
  const oldest = results.length > 0 ? Math.min(...results.map(timeOf)) : Number.NEGATIVE_INFINITY
  const known = new Set(results.map((result) => `${result.region} ${timeOf(result)}`))
  const missing = votes.flatMap((vote): RegionCheckResult[] => {
    if (vote.checkedAt === null || vote.status === null) return []
    const time = Date.parse(vote.checkedAt)
    if (time < oldest || known.has(`${vote.region} ${time}`)) return []
    return [
      {
        region: vote.region,
        checkedAt: vote.checkedAt,
        status: vote.status,
        responseTimeMs: vote.responseTimeMs ?? 0,
        statusCode: vote.statusCode,
        error: vote.error,
      },
    ]
  })
  return [...results, ...missing].sort((a, b) => timeOf(b) - timeOf(a))
}

export function resultsUntil(results: RegionCheckResult[], evaluatedAt: string): RegionCheckResult[] {
  const end = Date.parse(evaluatedAt)
  return results.filter((result) => timeOf(result) <= end)
}

export function currentRun(results: RegionCheckResult[], region: string, windowMs: number): Run | null {
  const newestFirst = results.filter((result) => result.region === region).sort((a, b) => timeOf(b) - timeOf(a))
  const latest = newestFirst[0]
  if (!latest) return null
  let first = latest
  let checks = 1
  for (const older of newestFirst.slice(1)) {
    if (timeOf(first) - timeOf(older) >= windowMs) {
      return { status: latest.status, since: first.checkedAt, checks, start: 'after-gap' }
    }
    if (older.status !== latest.status) {
      return { status: latest.status, since: first.checkedAt, checks, start: 'exact' }
    }
    first = older
    checks += 1
  }
  return { status: latest.status, since: first.checkedAt, checks, start: 'at-least' }
}
