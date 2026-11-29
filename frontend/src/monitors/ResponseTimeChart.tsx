import { useId, useMemo, useState, type KeyboardEvent, type MouseEvent } from 'react'
import type { CheckResult } from '../api/monitors.ts'
import { buildChart, nearestIndex, summarize } from './chartGeometry.ts'
import { useElementWidth } from './useElementWidth.ts'

function describe(result: CheckResult): string {
  const time = new Date(result.checkedAt).toLocaleString()
  if (result.status === 'UP') return `${time} · Up · ${result.responseTimeMs} ms`
  return `${time} · Down${result.error ? ` · ${result.error}` : ''}`
}

// Response time of the up checks as a line; down checks as red marks on the baseline.
// Keyboard: focus the chart, then Left/Right step through checks, Home/End jump to the ends.
// More than this many missed checks in a row breaks the line instead of drawing across the gap.
const MISSED_CHECKS_BEFORE_GAP = 3

export function ResponseTimeChart({ results, intervalSeconds }: { results: CheckResult[]; intervalSeconds?: number }) {
  const [containerRef, width] = useElementWidth<HTMLDivElement>(640)
  const maxGapMs = intervalSeconds ? intervalSeconds * 1000 * MISSED_CHECKS_BEFORE_GAP : undefined
  const layout = useMemo(() => buildChart(results, width, { maxGapMs }), [results, width, maxGapMs])
  const summary = useMemo(() => summarize(results), [results])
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
    if (box.width === 0) return
    const x = ((event.clientX - box.left) / box.width) * layout.width
    setSelected(nearestIndex(layout.points, x))
  }

  const summaryText =
    summary.average === null
      ? `None of the last ${summary.total} checks were up.`
      : `Up checks: fastest ${summary.fastest} ms, average ${summary.average} ms, slowest ${summary.slowest} ms. ` +
        `${summary.down} of the last ${summary.total} checks were down.`

  return (
    <section className="chart-panel" aria-labelledby={`${summaryId}-title`}>
      <h2 id={`${summaryId}-title`}>Response time</h2>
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
              {layout.segments.map((d) => (
                <path key={d} className="response-line" d={d} />
              ))}
              {layout.dots.map((dot) => (
                <circle key={`${dot.x}-${dot.y}`} className="response-dot" cx={dot.x} cy={dot.y} r={2.5} />
              ))}
              {layout.points.map((p) =>
                p.y === null ? (
                  <rect key={p.result.checkedAt} className="down-mark" x={p.x - 1.5} y={layout.plot.bottom - 8} width={3} height={8} />
                ) : null,
              )}
              {point && (
                <g className="chart-cursor">
                  <line x1={point.x} x2={point.x} y1={layout.plot.top} y2={layout.plot.bottom} />
                  <circle cx={point.x} cy={point.y ?? layout.plot.bottom - 4} r={4} className={point.y === null ? 'down' : 'up'} />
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
      {/* only with a chart: with no checks, the message above already says so */}
      {layout && (
        <p id={summaryId} className="muted chart-summary">
          {summaryText}
          {layout.xTicks.length > 1 && ` From ${layout.xTicks[0].label} to ${layout.xTicks[layout.xTicks.length - 1].label}.`}
        </p>
      )}
    </section>
  )
}
