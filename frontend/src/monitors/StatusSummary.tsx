import { Link } from 'react-router'
import { STATUS_LABELS, type MonitorStatus, type StatusCounts } from './status.ts'

const ORDER: MonitorStatus[] = ['down', 'up', 'paused', 'pending', 'unknown']

// openIncidents is null when they couldn't be loaded; the monitor counts still show.
export function StatusSummary({ counts, openIncidents }: { counts: StatusCounts; openIncidents: number | null }) {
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
      <Link to="/incidents" className={`incident-tile${openIncidents ? ' has-open' : ''}`}>
        <span>Ongoing incidents</span>
        <strong>{openIncidents ?? '–'}</strong>
      </Link>
    </section>
  )
}
