import { useMemo } from 'react'
import type { Incident } from '../api/incidents.ts'
import type { Monitor, RegionCheckResult } from '../api/monitors.ts'
import type { EvaluatedQuorum } from '../api/quorum.ts'
import type { RegionUptime } from '../api/uptime.ts'
import { formatMoment } from '../incidents/format.ts'
import { DetailLanes } from './DetailLanes.tsx'
import { explain } from './explain.ts'
import { markersFor, type Histories } from './incidentMarkers.ts'
import { buildLanes, DETAIL_COLUMNS } from './regionLanes.ts'
import { currentRun, resultsUntil, withVotes } from './regionRuns.ts'
import { RegionTable, type RegionRow } from './RegionTable.tsx'
import { quorumStatus, verdictOf } from './verdict.ts'

type Props = {
  monitor: Monitor
  quorum: EvaluatedQuorum | null
  feedError: string | null
  loading: boolean
  regions: string[]
  results: RegionCheckResult[]
  limit: number
  incidents: Incident[] | null
  histories: Histories
  uptime: RegionUptime[] | null
}

export function QuorumPanel(props: Props) {
  const { quorum, feedError, loading, regions, results, uptime } = props
  if (quorum) return <KnownQuorum {...props} quorum={quorum} />

  const rows = regions.map((region): RegionRow => {
    const last = results.find((result) => result.region === region) ?? null
    return { region, vote: null, run: null, last }
  })
  return (
    <section className="quorum-panel" aria-labelledby="verdict">
      <div className="quorum-head">
        <div>
          <h2 id="verdict" className="verdict unknown">
            <span className="status-dot unknown" aria-hidden="true" />
            {loading ? 'Loading the verdict...' : 'Verdict unavailable'}
          </h2>
          {!loading && (
            <p>
              {feedError
                ? `Couldn't load the live quorum. ${feedError}`
                : "This monitor isn't in the live quorum yet."}{' '}
              {rows.length > 0 && 'The table shows what each region reported last, which may be out of date.'}
            </p>
          )}
        </div>
      </div>
      {!loading && rows.length > 0 && <RegionTable rows={rows} regions={regions} current={false} uptime={uptime} />}
    </section>
  )
}

function KnownQuorum(props: Props & { quorum: EvaluatedQuorum }) {
  const { monitor, quorum, feedError, regions, results, limit, incidents, histories, uptime } = props
  const { evaluatedAt, windowMs, votes } = quorum
  const current = feedError === null
  const { lanes, rows, runs } = useMemo(() => {
    const all = withVotes(results, votes)
    const known = resultsUntil(all, evaluatedAt)
    const runs = new Map(votes.map(({ region }) => [region, currentRun(known, region, windowMs)]))
    return {
      runs,
      rows: votes.map((vote): RegionRow => ({
        region: vote.region,
        vote,
        run: runs.get(vote.region) ?? null,
        last: current ? lastOf(known, vote) : (results.find((result) => result.region === vote.region) ?? lastOf(known, vote)),
      })),
      lanes: buildLanes({
        results: all,
        regions: votes.map((vote) => vote.region),
        intervalSeconds: monitor.intervalSeconds,
        windowMs,
        evaluatedAt,
        limit: results.length >= limit ? limit : Number.POSITIVE_INFINITY,
        columnCount: DETAIL_COLUMNS,
      }),
    }
  }, [current, results, votes, evaluatedAt, windowMs, monitor.intervalSeconds, limit])

  const { columns } = lanes
  const markers = useMemo(
    () => incidents && markersFor(incidents, histories, columns[0].from, columns[columns.length - 1].to),
    [incidents, histories, columns],
  )
  const verdict = verdictOf(quorum)
  const reopenedAt = incidents?.find((incident) => incident.id === quorum.incident?.id)?.lastReopenedAt ?? null
  const status = quorumStatus(quorum)

  return (
    <section className={`quorum-panel${current ? '' : ' outdated'}`} aria-labelledby="verdict">
      {!current && (
        <p className="refresh-error" role="status">
          Couldn't refresh the live quorum, so this is what was last known. {feedError}
        </p>
      )}
      <div className="quorum-head">
        <div>
          <h2 id="verdict" className={`verdict ${current ? status : 'unknown'}`}>
            <span className={`status-dot ${current ? status : 'unknown'}`} aria-hidden="true" />
            {current ? verdict.text : `Last known: ${verdict.text}`}
          </h2>
          {!current && <p className="as-of">As of {formatMoment(evaluatedAt)}</p>}
          <p>{explain(quorum, runs, reopenedAt)}</p>
        </div>
        <Meter quorum={quorum} current={current} />
      </div>
      <DetailLanes data={lanes} markers={markers} regions={regions} required={quorum.requiredRegions} />
      <RegionTable rows={rows} regions={regions} current={current} uptime={uptime} />
    </section>
  )
}

function lastOf(results: RegionCheckResult[], vote: EvaluatedQuorum['votes'][number]): RegionCheckResult | null {
  if (vote.checkedAt === null || vote.status === null) {
    return results.find((result) => result.region === vote.region) ?? null
  }
  return {
    region: vote.region,
    checkedAt: vote.checkedAt,
    status: vote.status,
    responseTimeMs: vote.responseTimeMs ?? 0,
    statusCode: vote.statusCode,
    error: vote.error,
  }
}

const SQUARES = { UP: 'up', DOWN: 'down', STALE: 'silent', NO_DATA: 'silent' } as const

function Meter({ quorum, current }: { quorum: EvaluatedQuorum; current: boolean }) {
  const total = quorum.votes.length
  return (
    <div
      className="quorum-meter"
      role="img"
      aria-label={`${quorum.downRegions} of ${total} regions report it down, ${quorum.requiredRegions} needed to count as down`}
    >
      <span>{current ? 'Regions reporting down' : 'Reported down then'}</span>
      <strong className={`num${current && quorum.downRegions > 0 ? ' down' : ''}`}>
        {quorum.downRegions}
        <small> of {total}</small>
      </strong>
      <span className="meter-squares">
        {quorum.votes.map(({ region, state }) => (
          <i key={region} className={current ? SQUARES[state] : 'silent'} title={region} />
        ))}
      </span>
      <small>{quorum.requiredRegions} needed to count as down</small>
    </div>
  )
}
