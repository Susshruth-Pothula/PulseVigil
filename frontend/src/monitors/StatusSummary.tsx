import { STATUS_LABELS, type MonitorStatus, type StatusCounts } from './status.ts'

const ORDER: MonitorStatus[] = ['down', 'up', 'paused', 'pending', 'unknown']

export function StatusSummary({ counts }: { counts: StatusCounts }) {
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
    </section>
  )
}
