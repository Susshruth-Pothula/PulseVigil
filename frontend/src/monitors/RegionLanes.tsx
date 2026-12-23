import { memo } from 'react'
import { cellText, majorityText } from './laneText.ts'
import { buildLanes, type LaneInput } from './regionLanes.ts'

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
