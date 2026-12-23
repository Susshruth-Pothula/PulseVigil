import type { RegionCheckResult } from '../api/monitors.ts'
import type { RegionVote } from '../api/quorum.ts'
import type { RegionUptime } from '../api/uptime.ts'
import { formatMoment } from '../incidents/format.ts'
import type { Run } from './regionRuns.ts'
import { RegionSwatch } from './RegionSwatch.tsx'
import { formatUptime } from './uptime.ts'

export type RegionRow = { region: string; vote: RegionVote | null; run: Run | null; last: RegionCheckResult | null }

type Props = { rows: RegionRow[]; regions: string[]; current: boolean; uptime: RegionUptime[] | null }

function runText({ status, since, checks, start }: Run): string {
  const verb = status === 'UP' ? 'Up' : 'Failing'
  const at = formatMoment(since)
  const counted = `${checks} ${checks === 1 ? 'check' : 'checks'}`
  if (start === 'at-least') return `${verb} since at least ${at}, ${counted} loaded`
  if (start === 'after-gap') return `${verb} since ${at}, ${counted} after a gap`
  return `${verb} since ${at}, ${counted}`
}

function resultText(result: RegionCheckResult): string {
  if (result.status === 'UP') return result.statusCode ? `HTTP ${result.statusCode}` : 'Up'
  return result.error ?? (result.statusCode ? `HTTP ${result.statusCode}` : 'Failed')
}

function statusOf({ vote, run }: RegionRow, current: boolean): { className: string; text: string } {
  if (!current || vote === null) return { className: 'old', text: 'Not known right now' }
  if (vote.state === 'NO_DATA') return { className: 'old', text: 'No recent result' }
  if (vote.state === 'STALE') return { className: 'old', text: 'Not reporting' }
  const text = run && run.status === vote.state ? runText(run) : vote.state === 'UP' ? 'Up' : 'Failing'
  return { className: vote.state === 'UP' ? 'up' : 'down', text }
}

export function RegionTable({ rows, regions, current, uptime }: Props) {
  return (
    <table className="region-table">
      <thead>
        <tr>
          <th scope="col">Region</th>
          <th scope="col">Now</th>
          <th scope="col">Last result</th>
          <th scope="col" className="right">
            Response
          </th>
          <th scope="col" className="right">
            Checked
          </th>
          <th scope="col" className="right">
            Uptime 24h
          </th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => {
          const status = statusOf(row, current)
          const old = status.className === 'old'
          const known = uptime?.find((entry) => entry.region === row.region)
          return (
            <tr key={row.region}>
              <th scope="row">
                <RegionSwatch regions={regions} region={row.region} />
                {row.region}
              </th>
              <td className={`region-now ${status.className}`}>{status.text}</td>
              <td className={`region-last ${old ? 'old' : row.last?.status === 'DOWN' ? 'down' : ''}`}>
                {row.last === null
                  ? '–'
                  : old
                    ? `${row.last.status === 'UP' ? 'Was up' : 'Was failing'}: ${resultText(row.last)}`
                    : resultText(row.last)}
              </td>
              <td className={`right num ${old ? 'old' : ''}`} data-label="Response">
                {row.last ? `${row.last.responseTimeMs} ms` : '–'}
              </td>
              <td className={`right num ${old ? 'old' : ''}`} data-label="Checked">
                {row.last ? formatMoment(row.last.checkedAt) : '–'}
              </td>
              <td className="right num" data-label="Uptime 24h">
                {uptime === null ? '–' : known && known.uptime !== null ? formatUptime(known.uptime) : 'No data'}
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}
