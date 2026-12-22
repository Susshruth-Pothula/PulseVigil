import { Link } from 'react-router'
import type { EvaluatedQuorum, QuorumSnapshot } from '../api/quorum.ts'
import type { MonitorRowData } from './loadMonitors.ts'
import { LANE_COLUMNS } from './regionLanes.ts'
import { RegionLanes } from './RegionLanes.tsx'
import { formatInterval } from './status.ts'
import { formatUptime } from './uptime.ts'
import { quorumStatus, verdictOf } from './verdict.ts'

type RowProps = {
  row: MonitorRowData
  quorum: EvaluatedQuorum | undefined
  regions: string[]
  limit: number
  uptime: number | null | undefined
  canEdit: boolean
}

function MonitorTableRow({ row, quorum, regions, limit, uptime, canEdit }: RowProps) {
  const { monitor, results } = row
  const verdict = quorum && verdictOf(quorum)
  const latest = results?.[0]
  const shownSince = quorum ? Date.parse(quorum.evaluatedAt) - LANE_COLUMNS * monitor.intervalSeconds * 1000 : 0
  const response = latest && Date.parse(latest.checkedAt) >= shownSince ? `${latest.responseTimeMs} ms` : '–'

  return (
    <tr>
      <td className="monitor-cell">
        <div className="monitor-name">
          <span className={`status-dot ${quorum ? quorumStatus(quorum) : 'unknown'}`} aria-hidden="true" />
          <Link to={`/monitors/${monitor.id}`}>{monitor.name}</Link>
          {monitor.inMaintenance && <span className="tag">Maintenance</span>}
        </div>
        <div className="monitor-meta">
          {monitor.type}, every {formatInterval(monitor.intervalSeconds)}
          {monitor.target && (
            <>
              , <code title={monitor.target}>{monitor.target}</code>
            </>
          )}
        </div>
      </td>
      <td className="lanes-cell">
        {results === null ? (
          <span className="muted">Results couldn't be loaded</span>
        ) : quorum ? (
          <RegionLanes
            results={results}
            regions={regions}
            intervalSeconds={monitor.intervalSeconds}
            windowMs={quorum.windowMs}
            evaluatedAt={quorum.evaluatedAt}
            limit={limit}
          />
        ) : (
          <span className="muted">–</span>
        )}
      </td>
      <td className={`verdict-cell ${verdict?.tone ?? 'quiet'}`}>
        {verdict?.text ?? 'Unknown'}
        {verdict?.detail && <small>{verdict.detail}</small>}
      </td>
      <td className="right num hide-narrow">{response}</td>
      <td className="right num hide-narrow">
        {uptime === undefined ? (
          <span title="Uptime couldn't be loaded">–</span>
        ) : uptime === null ? (
          <span className="muted">No data</span>
        ) : (
          formatUptime(uptime)
        )}
      </td>
      {canEdit && (
        <td className="right">
          <Link to={`/monitors/${monitor.id}/edit`} className="row-action" aria-label={`Edit ${monitor.name}`}>
            Edit
          </Link>
        </td>
      )}
    </tr>
  )
}

type Props = {
  rows: MonitorRowData[]
  snapshot: QuorumSnapshot | null
  limit: number
  uptimeOf: (monitorId: number) => number | null | undefined
  canEdit: boolean
}

export function MonitorTable({ rows, snapshot, limit, uptimeOf, canEdit }: Props) {
  const regions = snapshot?.regions ?? []
  return (
    <>
      <table className="monitor-table">
        <thead>
          <tr>
            <th scope="col">Monitor</th>
            <th scope="col">Regions, last {LANE_COLUMNS} intervals</th>
            <th scope="col">Verdict</th>
            <th scope="col" className="right hide-narrow">
              Response
            </th>
            <th scope="col" className="right hide-narrow">
              Uptime 24h
            </th>
            {canEdit && (
              <th scope="col">
                <span className="visually-hidden">Actions</span>
              </th>
            )}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <MonitorTableRow
              key={row.monitor.id}
              row={row}
              quorum={snapshot?.monitors.get(row.monitor.id)}
              regions={regions}
              limit={limit}
              uptime={uptimeOf(row.monitor.id)}
              canEdit={canEdit}
            />
          ))}
        </tbody>
      </table>
      {regions.length > 0 && (
        <div className="lane-legend">
          <p>
            Each column is one check interval, newest on the right. Lanes from top to bottom: {regions.join(', ')}. A bar
            is red if any check in it failed. The thin line is the majority at the end of each interval, worked out from
            the stored results with today's regions and interval.
          </p>
          <ul>
            <li>
              <i className="up" /> Up
            </li>
            <li>
              <i className="down" /> Down
            </li>
            <li>
              <i className="held-up" /> <i className="held-down" /> No check, the last result still counts
            </li>
            <li>
              <i className="none" /> No recent result, or no majority
            </li>
          </ul>
        </div>
      )}
    </>
  )
}
