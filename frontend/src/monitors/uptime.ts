import type { UptimeRow } from '../api/uptime.ts'

// The backend already rounded the percentage down to 3 decimals. It's shown as it came, never rounded again:
// rounding 99.999 up would show 100% when a check failed. Number-to-text drops trailing zeros (99.950 -> 99.95).
export function formatUptime(uptime: number): string {
  return `${uptime}%`
}

// A monitor's uptime as sent. null when it had no checks, or isn't in the list yet (added after uptime was
// loaded). undefined when the value isn't a usable number, so it shows as "couldn't load", never "NaN%".
export function rowUptime(row: UptimeRow | undefined): number | null | undefined {
  if (row === undefined || row.uptime === null) return null
  return typeof row.uptime === 'number' && Number.isFinite(row.uptime) ? row.uptime : undefined
}

function isCount(value: unknown): value is number {
  return Number.isSafeInteger(value) && (value as number) >= 0
}

// All monitors together, the same way the backend counts: every check counts once, so a monitor with many
// checks weighs more than one with few. Not an average of the percentages. Rounded down to 3 decimals like
// the backend. null when there were no checks at all; undefined when a count isn't a whole number from 0 up,
// or more checks were up than were made, so nothing made-up (or NaN) is shown.
export function overallUptime(rows: UptimeRow[]): number | null | undefined {
  let checks = 0n
  let upChecks = 0n
  for (const row of rows) {
    if (!isCount(row.checks) || !isCount(row.upChecks) || row.upChecks > row.checks) return undefined
    checks += BigInt(row.checks)
    upChecks += BigInt(row.upChecks)
  }
  if (checks === 0n) return null
  // whole numbers only, so the rounding down is exact: thousandths of a percent, then back to a percentage
  return Number((upChecks * 100_000n) / checks) / 1000
}

// The error budget left as a percentage. The backend sends a fraction with 4 decimals, so this is exact to
// 2 decimals; Math.round only removes the floating-point noise of * 100 (0.1235 * 100 = 12.350000000000001).
export function budgetPercent(remaining: number): number {
  return Math.round(remaining * 10_000) / 100
}
