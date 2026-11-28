import type { CheckResult, Monitor } from '../api/monitors.ts'

// results is null when that monitor's results couldn't be loaded
export type MonitorView = { monitor: Monitor; results: CheckResult[] | null }

export type MonitorStatus = 'up' | 'down' | 'paused' | 'pending' | 'unknown'

export const STATUS_LABELS: Record<MonitorStatus, string> = {
  up: 'Up',
  down: 'Down',
  paused: 'Paused',
  pending: 'Pending',
  unknown: 'Unknown',
}

export function statusOf({ monitor, results }: MonitorView): MonitorStatus {
  if (!monitor.enabled) return 'paused'
  if (results === null) return 'unknown'
  if (results.length === 0) return 'pending'
  return results[0].status === 'UP' ? 'up' : 'down'
}

// Share of the given checks that were up, to one decimal. This is a success rate over
// a number of checks, not uptime over a period of time.
export function successRate(results: CheckResult[] | null): number | null {
  if (!results || results.length === 0) return null
  const up = results.filter((r) => r.status === 'UP').length
  return Math.round((up / results.length) * 1000) / 10
}

export type StatusCounts = Record<MonitorStatus, number>

export function countByStatus(views: MonitorView[]): StatusCounts {
  const counts: StatusCounts = { up: 0, down: 0, paused: 0, pending: 0, unknown: 0 }
  for (const view of views) {
    counts[statusOf(view)] += 1
  }
  return counts
}

export function formatInterval(seconds: number): string {
  if (seconds % 3600 === 0) return `${seconds / 3600} h`
  if (seconds % 60 === 0) return `${seconds / 60} min`
  return `${seconds}s`
}

// Runs fn over items with at most `limit` calls in flight at once, keeping the results in order.
export async function mapWithLimit<T, R>(items: T[], limit: number, fn: (item: T) => Promise<R>): Promise<R[]> {
  const results = new Array<R>(items.length)
  let next = 0
  async function worker() {
    while (next < items.length) {
      const index = next++
      results[index] = await fn(items[index])
    }
  }
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, worker))
  return results
}
