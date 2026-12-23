import { useId, useMemo, useState, type KeyboardEvent, type MouseEvent } from 'react'
import type { RegionCheckResult } from '../api/monitors.ts'
import { formatMoment } from '../incidents/format.ts'
import { buildChart, FAILED_ROW, nearestIndex, summarize } from './chartGeometry.ts'
import { outcome } from './laneText.ts'
import { RegionSwatch } from './RegionSwatch.tsx'
import { regionClass } from './regionColour.ts'
import { useElementWidth } from './useElementWidth.ts'

function describe(result: RegionCheckResult): string {
  return `${result.region}, ${formatMoment(result.checkedAt)}: ${outcome(result)}`
}

const MISSED_CHECKS_BEFORE_GAP = 3

type Props = { results: RegionCheckResult[]; regions: string[]; intervalSeconds?: number }

export function ResponseTimeChart({ results, regions, intervalSeconds }: Props) {
  const [containerRef, width] = useElementWidth<HTMLDivElement>(640)
  const maxGapMs = intervalSeconds ? intervalSeconds * 1000 * MISSED_CHECKS_BEFORE_GAP : undefined
  const layout = useMemo(() => buildChart(results, regions, width, { maxGapMs }), [results, regions, width, maxGapMs])
  const summary = useMemo(() => summarize(results), [results])
  const averages = useMemo(
    () =>
      regions
        .map((region) => ({ region, results: results.filter((result) => result.region === region) }))
        .filter((entry) => entry.results.length > 0)
        .map((entry) => ({ region: entry.region, average: summarize(entry.results).average })),
    [results, regions],
  )
  const [selected, setSelected] = useState<number | null>(null)
  const summaryId = useId()

  const count = layout?.points.length ?? 0
  const index = selected === null || count === 0 ? null : Math.min(selected, count - 1)
  const point = layout && index !== null ? layout.points[index] : null

  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (count === 0) return
    const lastIndex = count - 1
    const moves: Record<string, (i: number) => number> = {
      ArrowLeft: (i) => Math.max(0, i - 1),
      ArrowRight: (i) => Math.min(lastIndex, i + 1),
      Home: () => 0,
      End: () => lastIndex,
    }
    const move = moves[event.key]
    if (move) {
      event.preventDefault()
      setSelected((i) => move(i ?? lastIndex))
    } else if (event.key === 'Escape') {
      setSelected(null)
    }
  }

  function handleMouseMove(event: MouseEvent<SVGSVGElement>) {
    if (!layout) return
    const box = event.currentTarget.getBoundingClientRect()
    if (box.width === 0 || box.height === 0) return
    const x = ((event.clientX - box.left) / box.width) * layout.width
    const y = ((event.clientY - box.top) / box.height) * layout.height
    setSelected(nearestIndex(layout.points, x, y))
  }

  const summaryText =
    summary.average === null
      ? `None of the last ${summary.total} checks were up.`
      : `Up checks: fastest ${summary.fastest} ms, average ${summary.average} ms, slowest ${summary.slowest} ms. ` +
        `${summary.down} of the last ${summary.total} checks were down.`

  return (
    <section className="chart-panel" aria-labelledby={`${summaryId}-title`}>
      <h2 id={`${summaryId}-title`}>Response time</h2>
      {layout && (
        <ul className="chart-legend" aria-label="Regions in the chart">
          {averages.map(({ region, average }) => (
            <li key={region}>
              <RegionSwatch regions={regions} region={region} />
              {region} <span className="num">{average === null ? 'none up' : `${average} ms average`}</span>
            </li>
          ))}
          <li>
            <i className="failed-swatch" /> Failed check, one row per region
          </li>
        </ul>
      )}
      <div ref={containerRef} className="chart-area">
        {!layout ? (
          <p className="muted">No checks yet. The chart fills in as checks come in.</p>
        ) : (
          <div
            className="chart-focus"
            tabIndex={0}
            role="group"
            aria-label={`Response time chart for the last ${count} checks. Use the left and right arrow keys to read each check.`}
            aria-describedby={summaryId}
            onKeyDown={handleKeyDown}
            onFocus={() => setSelected((i) => i ?? count - 1)}
            onBlur={() => setSelected(null)}
          >
            <svg
              width={layout.width}
              height={layout.height}
              aria-hidden="true"
              onMouseMove={handleMouseMove}
              onMouseLeave={() => setSelected(null)}
            >
              {layout.yTicks.map((tick) => (
                <g key={tick.value}>
                  <line className="grid-line" x1={layout.plot.left} x2={layout.plot.right} y1={tick.y} y2={tick.y} />
                  <text className="axis-label" x={layout.plot.left - 8} y={tick.y} textAnchor="end" dominantBaseline="middle">
                    {tick.value} ms
                  </text>
                </g>
              ))}
              {layout.xTicks.map((tick, i) => (
                <text
                  key={`${tick.label}-${i}`}
                  className="axis-label"
                  x={tick.x}
                  y={layout.height - 8}
                  textAnchor={i === 0 && layout.xTicks.length > 1 ? 'start' : i === layout.xTicks.length - 1 && layout.xTicks.length > 1 ? 'end' : 'middle'}
                >
                  {tick.label}
                </text>
              ))}
              {layout.series.map(({ region, segments, dots }) => (
                <g key={region} className={`region-line ${regionClass(regions, region)}`} data-region={region}>
                  {segments.map((d) => (
                    <path key={d} className="response-line" d={d} />
                  ))}
                  {dots.map((dot) => (
                    <circle key={`${dot.x}-${dot.y}`} className="response-dot" cx={dot.x} cy={dot.y} r={2.5} />
                  ))}
                </g>
              ))}
              {layout.points.map((p) =>
                p.y === null ? (
                  <rect
                    key={`${p.result.region}-${p.result.checkedAt}`}
                    className="down-mark"
                    x={p.x - 1.5}
                    y={p.markY - FAILED_ROW / 2 + 1}
                    width={3}
                    height={FAILED_ROW - 1}
                  />
                ) : null,
              )}
              {point && (
                <g className="chart-cursor">
                  <line x1={point.x} x2={point.x} y1={layout.plot.top} y2={point.markY} />
                  <circle cx={point.x} cy={point.y ?? point.markY} r={4} className={point.y === null ? 'down' : regionClass(regions, point.result.region)} />
                </g>
              )}
            </svg>
          </div>
        )}
      </div>
      {layout && (
        <p className="chart-readout" aria-live="polite">
          {point ? describe(point.result) : 'Hover over the chart, or focus it and use the arrow keys, to read single checks.'}
        </p>
      )}
      {layout && (
        <p id={summaryId} className="muted chart-summary">
          {summaryText}
          {layout.xTicks.length > 1 && ` From ${layout.xTicks[0].label} to ${layout.xTicks[layout.xTicks.length - 1].label}.`}
        </p>
      )}
    </section>
  )
}
