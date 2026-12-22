import { Link } from 'react-router'
import { formatClock } from '../incidents/format.ts'
import { formatUptime } from './uptime.ts'
import type { Overview, QuorumStatus } from './verdict.ts'

const COUNTS: [QuorumStatus, string][] = [
  ['down', 'Down'],
  ['up', 'Up'],
  ['paused', 'Paused'],
  ['pending', 'Pending'],
]

type Props = { overview: Overview | null; uptime: number | null | undefined }

export function Readout({ overview, uptime }: Props) {
  const since = overview?.oldestOpenSince
  return (
    <dl className="readout" aria-label="Overview">
      {COUNTS.map(([status, label]) => (
        <div key={status} className={overview?.[status] ? status : 'zero'}>
          <dt>{label}</dt>
          <dd className="num">{overview ? overview[status] : '–'}</dd>
        </div>
      ))}
      <div>
        <dt>Uptime 24h, all monitors</dt>
        <dd className="num">{uptime === undefined ? '–' : uptime === null ? 'No data' : formatUptime(uptime)}</dd>
      </div>
      <div className={overview?.openIncidents ? 'down' : 'zero'}>
        <dt>Open incidents</dt>
        <dd className="num">
          <Link to="/incidents">
            {overview ? overview.openIncidents : '–'}
            {since && (
              <small>
                {overview.openIncidents > 1 ? 'oldest since' : 'since'} {formatClock(since)}
              </small>
            )}
          </Link>
        </dd>
      </div>
    </dl>
  )
}
