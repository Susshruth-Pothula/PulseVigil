import { Link } from 'react-router'
import { STATUS_LABELS, type MonitorStatus, type StatusCounts } from './status.ts'
import { formatUptime } from './uptime.ts'

const ORDER: MonitorStatus[] = ['down', 'up', 'paused', 'pending', 'unknown']

type Props = {
  counts: StatusCounts
  // null when they couldn't be loaded; the monitor counts still show
  openIncidents: number | null
  // all monitors together; null when there were no checks, undefined when uptime couldn't be loaded
  uptime: number | null | undefined
}

export function StatusSummary({ counts, openIncidents, uptime }: Props) {
  return (
    <section className="summary-panel" aria-labelledby="summary-title">
      <h2 id="summary-title">Current status</h2>
      <dl className="summary-grid">
        {ORDER.map((status) => (
          <div key={status} className={`summary-tile ${status}`}>
            <dt>{STATUS_LABELS[status]}</dt>
            <dd>{counts[status]}</dd>
          </div>
        ))}
      </dl>
      <p className="uptime-tile">
        <span>Uptime 24h, all monitors</span>
        <strong>{uptime === undefined ? '–' : uptime === null ? 'No data' : formatUptime(uptime)}</strong>
      </p>
      <Link to="/incidents" className={`incident-tile${openIncidents ? ' has-open' : ''}`}>
        <span>Ongoing incidents</span>
        <strong>{openIncidents ?? '–'}</strong>
      </Link>
    </section>
  )
}
