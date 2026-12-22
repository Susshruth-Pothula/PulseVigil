import { memo } from 'react'
import type { RegionCheckResult } from '../api/monitors.ts'
import { buildLanes, type Cell, type Column, type LaneInput, type MajorityCell } from './regionLanes.ts'

function clock(time: number | string): string {
  return new Date(time).toLocaleTimeString()
}

function outcome(result: RegionCheckResult): string {
  if (result.status === 'UP') return `up in ${result.responseTimeMs} ms`
  return `down${result.error ? `, ${result.error}` : result.statusCode ? `, HTTP ${result.statusCode}` : ''}`
}

function cellText({ checks, failed, last, state }: Cell, column: Column): string {
  if (checks.length === 1) return `${clock(checks[0].checkedAt)}: ${outcome(checks[0])}`
  const span = `${clock(column.from)} to ${clock(column.to)}`
  if (checks.length > 1) return `${span}: ${failed} of ${checks.length} checks failed`
  if (last && state !== 'none') return `${span}: no check, ${clock(last.checkedAt)} still counts (${outcome(last)})`
  return `${span}: ${column.loaded ? 'no result' : 'older results not loaded'}`
}

function majorityText({ state, up, down, loaded }: MajorityCell, column: Column, regions: number): string {
  if (state === 'none' && !loaded) return `Majority at ${clock(column.to)}: older results not loaded`
  const verdict = state === 'none' ? 'no majority' : state
  return `Majority at ${clock(column.to)}: ${verdict}, ${up} up and ${down} down of ${regions}`
}

export const RegionLanes = memo(function RegionLanes(props: LaneInput) {
  const { columns, lanes, majority } = buildLanes(props)
  const summary = lanes.map(({ region, cells }) => {
    const checked = cells.filter((cell) => cell.checks.length > 0).length
    const failed = cells.filter((cell) => cell.failed > 0).length
    return checked === 0 ? `${region} no checks` : `${region} failed in ${failed} of ${checked}`
  })
  const majorityDown = majority.filter((cell) => cell.state === 'down').length

  return (
    <div
      className="region-lanes"
      role="img"
      aria-label={`Last ${columns.length} intervals: ${summary.join(', ')}. Majority down in ${majorityDown}.`}
    >
      {lanes.map((lane) => (
        <div key={lane.region} className="lane">
          {lane.cells.map((cell, i) => (
            <b key={i} className={cell.state} title={`${lane.region}, ${cellText(cell, columns[i])}`} />
          ))}
        </div>
      ))}
      <div className="lane majority">
        {majority.map((cell, i) => (
          <b key={i} className={cell.state} title={majorityText(cell, columns[i], lanes.length)} />
        ))}
      </div>
    </div>
  )
})
