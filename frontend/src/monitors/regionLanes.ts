import type { RegionCheckResult } from '../api/monitors.ts'
import type { VoteState } from '../api/quorum.ts'
import { majorityOf } from './verdict.ts'

export const LANE_COLUMNS = 30
export const DETAIL_COLUMNS = 40
export const MAX_RESULTS = 500
const WINDOW_COLUMNS = 4

export type CellState = 'up' | 'down' | 'held-up' | 'held-down' | 'none'
export type Column = { from: number; to: number; loaded: boolean }
export type Cell = { state: CellState; checks: RegionCheckResult[]; failed: number; last: RegionCheckResult | null }
export type Lane = { region: string; cells: Cell[] }
export type MajorityCell = { state: 'up' | 'down' | 'none'; up: number; down: number; loaded: boolean }
export type RegionLanes = { columns: Column[]; lanes: Lane[]; majority: MajorityCell[] }

export type LaneInput = {
  results: RegionCheckResult[]
  regions: string[]
  intervalSeconds: number
  windowMs: number
  evaluatedAt: string
  limit: number
  columnCount?: number
}

type Timed = { time: number; result: RegionCheckResult }
type Vote = { state: VoteState; result: RegionCheckResult | null }

export function resultsLimit(regionCount: number, columnCount = LANE_COLUMNS): number {
  return Math.min(MAX_RESULTS, (columnCount + WINDOW_COLUMNS) * Math.max(1, regionCount))
}

function voteAt(newestFirst: Timed[], at: number, windowMs: number): Vote {
  const latest = newestFirst.find(({ time }) => time <= at)
  if (!latest) return { state: 'NO_DATA', result: null }
  return { state: latest.time > at - windowMs ? latest.result.status : 'STALE', result: latest.result }
}

function cellOf(newestFirst: Timed[], column: Column, vote: Vote): Cell {
  const checks = newestFirst
    .filter(({ time }) => time > column.from && time <= column.to)
    .map(({ result }) => result)
  const failed = checks.filter((check) => check.status === 'DOWN').length
  let state: CellState = 'none'
  if (failed > 0) state = 'down'
  else if (checks.length > 0) state = column.loaded ? 'up' : 'none'
  else if (vote.state === 'UP') state = 'held-up'
  else if (vote.state === 'DOWN') state = 'held-down'
  return { state, checks, failed, last: vote.result }
}

export function buildLanes({
  results,
  regions,
  intervalSeconds,
  windowMs,
  evaluatedAt,
  limit,
  columnCount = LANE_COLUMNS,
}: LaneInput): RegionLanes {
  const end = Date.parse(evaluatedAt)
  const intervalMs = intervalSeconds * 1000
  const timed = results
    .map((result) => ({ time: Date.parse(result.checkedAt), result }))
    .sort((a, b) => b.time - a.time)
  const loadedFrom = results.length >= limit ? (timed.at(-1)?.time ?? end) : Number.NEGATIVE_INFINITY

  const columns = Array.from({ length: columnCount }, (_, i) => {
    const to = end - (columnCount - 1 - i) * intervalMs
    return { from: to - intervalMs, to, loaded: to - intervalMs >= loadedFrom }
  })
  const voters = regions.map((region) => {
    const newestFirst = timed.filter(({ result }) => result.region === region)
    return { region, newestFirst, votes: columns.map((column) => voteAt(newestFirst, column.to, windowMs)) }
  })
  const lanes = voters.map(({ region, newestFirst, votes }) => ({
    region,
    cells: columns.map((column, i) => cellOf(newestFirst, column, votes[i])),
  }))

  const required = majorityOf(regions.length)
  const majority = columns.map((column, i): MajorityCell => {
    const up = voters.filter(({ votes }) => votes[i].state === 'UP').length
    const down = voters.filter(({ votes }) => votes[i].state === 'DOWN').length
    return {
      state: down >= required ? 'down' : up >= required ? 'up' : 'none',
      up,
      down,
      loaded: column.to - windowMs >= loadedFrom,
    }
  })
  return { columns, lanes, majority }
}
