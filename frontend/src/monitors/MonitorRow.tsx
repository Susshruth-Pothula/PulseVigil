import { Link } from 'react-router'
import { HeartbeatBars } from './HeartbeatBars.tsx'
import { formatInterval, STATUS_LABELS, statusOf, type MonitorView } from './status.ts'
import { formatUptime } from './uptime.ts'

// uptime: the monitor's 24h uptime (null when it had no checks), or undefined when uptime couldn't be loaded
type Props = { view: MonitorView; canEdit: boolean; uptime: number | null | undefined }

export function MonitorRow({ view, canEdit, uptime }: Props) {
  const { monitor, results } = view
  const status = statusOf(view)
  const latest = results?.[0]

  const meta = [monitor.type, `every ${formatInterval(monitor.intervalSeconds)}`]
  if (latest) meta.push(`${latest.responseTimeMs} ms`)

  return (
    <li className={canEdit ? 'monitor-row with-actions' : 'monitor-row'}>
      <span className={`status-dot ${status}`} aria-hidden="true" />
      <div className="monitor-main">
        <div className="monitor-name" title={monitor.target}>
          <Link to={`/monitors/${monitor.id}`}>{monitor.name}</Link>
        </div>
        <div className="monitor-meta">
          <span className={`status-label ${status}`}>{STATUS_LABELS[status]}</span>
          {monitor.inMaintenance && <span className="maintenance-badge">Maintenance</span>}
          {' · '}
          {meta.join(' · ')}
        </div>
      </div>
      <HeartbeatBars results={results} />
      <div className="uptime-cell">
        {uptime === undefined ? (
          <span className="muted" title="Uptime couldn't be loaded">
            –
          </span>
        ) : uptime === null ? (
          <span className="muted">No data</span>
        ) : (
          <span className={`rate ${status}`}>{formatUptime(uptime)}</span>
        )}
        <span className="rate-label">uptime 24h</span>
      </div>
      {canEdit && (
        <Link
          to={`/monitors/${monitor.id}/edit`}
          className="row-action"
          aria-label={`Edit ${monitor.name}`}
        >
          Edit
        </Link>
      )}
    </li>
  )
}
