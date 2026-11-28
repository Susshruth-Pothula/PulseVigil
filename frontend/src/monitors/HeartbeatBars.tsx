import { RECENT_CHECKS, type CheckResult } from '../api/monitors.ts'

// One bar per recent check, oldest on the left. Empty slots fill up as checks come in.
export function HeartbeatBars({ results }: { results: CheckResult[] | null }) {
  const checks = results ? [...results].slice(0, RECENT_CHECKS).reverse() : []
  const empty = RECENT_CHECKS - checks.length
  const up = checks.filter((c) => c.status === 'UP').length

  const label = checks.length === 0 ? 'No checks yet' : `Last ${checks.length} checks: ${up} up, ${checks.length - up} down`

  return (
    <div className="heartbeat" role="img" aria-label={label}>
      {Array.from({ length: empty }, (_, i) => (
        <span key={`empty-${i}`} className="beat empty" />
      ))}
      {checks.map((check) => (
        <span
          key={check.checkedAt}
          className={`beat ${check.status === 'UP' ? 'up' : 'down'}`}
          title={`${check.status === 'UP' ? 'Up' : 'Down'} · ${new Date(check.checkedAt).toLocaleString()}`}
        />
      ))}
    </div>
  )
}
