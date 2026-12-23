import { formatClock, formatMoment } from '../incidents/format.ts'
import { placeLabels, type Marker, type Markers } from './incidentMarkers.ts'
import { LaneLegend } from './LaneLegend.tsx'
import { cellText, majorityText } from './laneText.ts'
import type { RegionLanes } from './regionLanes.ts'
import { RegionSwatch } from './RegionSwatch.tsx'
import { useElementWidth } from './useElementWidth.ts'

const LABEL_LEVELS = 3
const CHARACTER_PX = 6.2
const LABEL_PADDING_PX = 10
const NARROW_PX = 480

type Props = { data: RegionLanes; markers: Markers | null; regions: string[]; required: number }

function markerLabel({ kind, at }: Marker): string {
  return `${kind} ${formatMoment(at)}`
}

export function DetailLanes({ data, markers, regions, required }: Props) {
  const [trackRef, width] = useElementWidth<HTMLDivElement>(640)
  const { columns, lanes, majority } = data
  const from = columns[0].from
  const to = columns[columns.length - 1].to
  const shown = markers?.markers ?? []
  const labels = shown.map((marker) =>
    width < NARROW_PX ? `${marker.kind} ${formatClock(marker.at)}` : markerLabel(marker),
  )
  const places = placeLabels(
    shown,
    labels.map((label) => label.length * CHARACTER_PX + LABEL_PADDING_PX),
    width,
    LABEL_LEVELS,
  )
  const labelRows = Math.max(0, ...places.map((place) => (place === null ? 0 : place.level + 1)))

  return (
    <div className="detail-lanes">
      <div className="lane-stack" style={{ paddingTop: labelRows * 16 }}>
        <div ref={trackRef} className="marker-track">
          {shown.map((marker, i) => {
            const place = places[i]
            return (
              <span
                key={`${marker.incidentId}-${marker.kind}-${marker.at}`}
                className={`marker ${marker.kind}`}
                style={{ left: `${marker.position * 100}%` }}
                title={`Incident #${marker.incidentId} ${markerLabel(marker)}`}
              >
                {place && (
                  <span
                    style={{ top: (labelRows - 1 - place.level) * 16, left: place.left - marker.position * width }}
                  >
                    {labels[i]}
                  </span>
                )}
              </span>
            )
          })}
        </div>
        {lanes.map((lane) => {
          const checked = lane.cells.filter((cell) => cell.checks.length > 0).length
          const failed = lane.cells.filter((cell) => cell.failed > 0).length
          return (
            <div key={lane.region} className="lane-row">
              <span className="lane-name">
                <RegionSwatch regions={regions} region={lane.region} />
                <span title={lane.region}>{lane.region}</span>
              </span>
              <div
                className="lane"
                role="img"
                aria-label={
                  checked === 0
                    ? `${lane.region}: no checks in the last ${columns.length} intervals`
                    : `${lane.region}: failed in ${failed} of ${checked} intervals with checks`
                }
              >
                {lane.cells.map((cell, i) => (
                  <b key={i} className={cell.state} title={`${lane.region}, ${cellText(cell, columns[i])}`} />
                ))}
              </div>
            </div>
          )
        })}
        <div className="lane-row majority-row">
          <span className="lane-name">
            Majority
            <small>
              {required} of {lanes.length} needed
            </small>
          </span>
          <div
            className="lane"
            role="img"
            aria-label={`Majority: down at the end of ${majority.filter((cell) => cell.state === 'down').length} of the last ${columns.length} intervals`}
          >
            {majority.map((cell, i) => (
              <b key={i} className={cell.state} title={majorityText(cell, columns[i], lanes.length)} />
            ))}
          </div>
        </div>
        <div className="lane-row lane-axis num" aria-hidden="true">
          <span />
          <div>
            <span>{formatMoment(from)}</span>
            <span>{formatMoment(to)}</span>
          </div>
        </div>
      </div>
      {shown.length > 0 && (
        <ul className="visually-hidden" aria-label="Incident changes in these intervals">
          {shown.map((marker) => (
            <li key={`${marker.incidentId}-${marker.kind}-${marker.at}`}>
              Incident #{marker.incidentId} {markerLabel(marker)}
            </li>
          ))}
        </ul>
      )}
      <div className="lane-legend">
        <p>
          Each column is one check interval, newest on the right. A bar is red if any check in it failed. The majority is
          worked out at the end of each interval from the stored results, with today's regions and interval.
          {shown.length > 0 && ' The upright lines are the saved times when an incident opened, reopened or resolved.'}
        </p>
        {markers === null && <p>Couldn't load incidents, so their times aren't marked.</p>}
        {markers && !markers.complete && <p>Some earlier incident times are missing, so they aren't marked.</p>}
        <LaneLegend />
      </div>
    </div>
  )
}
