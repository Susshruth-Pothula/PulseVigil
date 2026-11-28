import { HeartbeatBars } from './HeartbeatBars.tsx'
import { formatInterval, STATUS_LABELS, statusOf, successRate, type MonitorView } from './status.ts'

export function MonitorRow({ view }: { view: MonitorView }) {
  const { monitor, results } = view
  const status = statusOf(view)
  const rate = successRate(results)
  const latest = results?.[0]

  const meta = [monitor.type, `every ${formatInterval(monitor.intervalSeconds)}`]
  if (latest) meta.push(`${latest.responseTimeMs} ms`)

  return (
    <li className="monitor-row">
      <span className={`status-dot ${status}`} aria-hidden="true" />
      <div className="monitor-main">
        <div className="monitor-name" title={monitor.target}>
          {monitor.name}
        </div>
        <div className="monitor-meta">
          <span className={`status-label ${status}`}>{STATUS_LABELS[status]}</span>
          {' · '}
          {meta.join(' · ')}
        </div>
      </div>
      <HeartbeatBars results={results} />
      <div className="success-rate">
        {rate === null ? (
          <span className="muted">–</span>
        ) : (
          <>
            <span className={`rate ${status}`}>{rate}%</span>
            <span className="rate-label">of last {results!.length} checks</span>
          </>
        )}
      </div>
    </li>
  )
}
