import type { UptimeRow } from '../api/uptime.ts'

export function formatUptime(uptime: number): string {
  return `${uptime}%`
}

export function rowUptime(row: UptimeRow | undefined): number | null | undefined {
  if (row === undefined || row.uptime === null) return null
  return typeof row.uptime === 'number' && Number.isFinite(row.uptime) ? row.uptime : undefined
}

function isCount(value: unknown): value is number {
  return Number.isSafeInteger(value) && (value as number) >= 0
}

export function overallUptime(rows: UptimeRow[]): number | null | undefined {
  let checks = 0n
  let upChecks = 0n
  for (const row of rows) {
    if (!isCount(row.checks) || !isCount(row.upChecks) || row.upChecks > row.checks) return undefined
    checks += BigInt(row.checks)
    upChecks += BigInt(row.upChecks)
  }
  if (checks === 0n) return null
  return Number((upChecks * 100_000n) / checks) / 1000
}

export function budgetPercent(remaining: number): number {
  return Math.round(remaining * 10_000) / 100
}
