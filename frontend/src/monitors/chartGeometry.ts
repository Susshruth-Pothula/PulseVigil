import type { CheckResult } from '../api/monitors.ts'

// Plain maths for the response time chart, kept apart from React so it's easy to test.

export type ChartPoint = {
  x: number
  // null for a down check: it's drawn as a marker on the baseline, not as a response time
  y: number | null
  result: CheckResult
}

export type ChartLayout = {
  width: number
  height: number
  plot: { left: number; right: number; top: number; bottom: number }
  // oldest first, left to right
  points: ChartPoint[]
  // SVG path data; the line breaks wherever a check was down
  segments: string[]
  // up checks with no up neighbour to join, drawn as dots so they don't disappear
  dots: { x: number; y: number }[]
  yTicks: { value: number; y: number }[]
  xTicks: { label: string; x: number }[]
}

const MARGIN = { left: 52, right: 14, top: 12, bottom: 28 }

// Rounds up to 1, 2 or 5 times a power of ten, so the axis ends on a readable number.
export function niceMax(value: number): number {
  if (value <= 0) return 100
  const power = 10 ** Math.floor(Math.log10(value))
  for (const step of [1, 2, 5, 10]) {
    if (step * power >= value) return step * power
  }
  return 10 * power
}

export function formatTime(iso: string): string {
  return new Date(iso).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
}

function formatDateTime(ms: number): string {
  return new Date(ms).toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' })
}

// Axis labels never sit closer together than this many pixels. Labels with a date are
// longer ("Nov 21, 04:41 PM"), so they need more room.
export const MIN_TICK_GAP = 80
export const MIN_DATE_TICK_GAP = 130
const MIN_AXIS_MS = 10

export type ChartOptions = {
  height?: number
  // Two up checks further apart than this aren't joined by the line (e.g. the checker was off).
  maxGapMs?: number
}

export function buildChart(results: CheckResult[], width: number, options: ChartOptions = {}): ChartLayout | null {
  const height = options.height ?? 220
  const maxGapMs = options.maxGapMs ?? Infinity
  if (results.length === 0) return null

  const oldestFirst = [...results].sort((a, b) => Date.parse(a.checkedAt) - Date.parse(b.checkedAt))
  const plot = {
    left: MARGIN.left,
    right: Math.max(MARGIN.left + 1, width - MARGIN.right),
    top: MARGIN.top,
    bottom: height - MARGIN.bottom,
  }
  const plotWidth = plot.right - plot.left
  const plotHeight = plot.bottom - plot.top

  const first = Date.parse(oldestFirst[0].checkedAt)
  const last = Date.parse(oldestFirst[oldestFirst.length - 1].checkedAt)
  const span = last - first
  const xOf = (iso: string) => (span === 0 ? plot.left + plotWidth / 2 : plot.left + ((Date.parse(iso) - first) / span) * plotWidth)

  const upTimes = oldestFirst.filter((r) => r.status === 'UP').map((r) => r.responseTimeMs)
  // at least 10 ms, so the axis stays sensible with only very fast checks or none up at all
  const maxMs = niceMax(Math.max(MIN_AXIS_MS, ...upTimes))
  const yOf = (ms: number) => plot.bottom - (ms / maxMs) * plotHeight

  const points: ChartPoint[] = oldestFirst.map((result) => ({
    x: xOf(result.checkedAt),
    y: result.status === 'UP' ? yOf(result.responseTimeMs) : null,
    result,
  }))

  // The line breaks at a down check, and across a stretch with no checks at all.
  const runs: { x: number; y: number }[][] = []
  let run: { x: number; y: number }[] = []
  let previousTime: number | null = null
  for (const point of points) {
    const time = Date.parse(point.result.checkedAt)
    const gapTooLong = previousTime !== null && time - previousTime > maxGapMs
    if (point.y === null || gapTooLong) {
      if (run.length) runs.push(run)
      run = []
    }
    if (point.y !== null) run.push({ x: point.x, y: point.y })
    previousTime = time
  }
  if (run.length) runs.push(run)

  const segments = runs
    .filter((r) => r.length > 1)
    .map((r) => r.map((p, i) => `${i === 0 ? 'M' : 'L'}${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(''))
  const dots = runs.filter((r) => r.length === 1).map((r) => r[0])

  const yTicks = [0, maxMs / 2, maxMs].map((value) => ({ value, y: yOf(value) }))

  // Start, middle and end of the time range, dropping any label that would crowd another.
  // The date is added when the range spans more than one day.
  const crossesDays = new Date(first).toDateString() !== new Date(last).toDateString()
  const label = (ms: number) => (crossesDays ? formatDateTime(ms) : formatTime(new Date(ms).toISOString()))
  const tickGap = crossesDays ? MIN_DATE_TICK_GAP : MIN_TICK_GAP
  const tickTimes = span === 0 ? [first] : [first, first + span / 2, last]
  const xTicks: { label: string; x: number }[] = []
  for (const ms of tickTimes) {
    const x = span === 0 ? plot.left + plotWidth / 2 : plot.left + ((ms - first) / span) * plotWidth
    const isLast = ms === last && span !== 0
    // the newest time always gets a label, so drop an earlier one that would crowd it
    if (isLast) {
      while (xTicks.length > 0 && x - xTicks[xTicks.length - 1].x < tickGap) xTicks.pop()
    } else if (xTicks.length > 0 && x - xTicks[xTicks.length - 1].x < tickGap) {
      continue
    }
    xTicks.push({ label: label(ms), x })
  }

  return { width, height, plot, points, segments, dots, yTicks, xTicks }
}

// Index of the point closest to an x position, for hover.
export function nearestIndex(points: ChartPoint[], x: number): number {
  let best = 0
  for (let i = 1; i < points.length; i++) {
    if (Math.abs(points[i].x - x) < Math.abs(points[best].x - x)) best = i
  }
  return best
}

export type ResponseSummary = { total: number; down: number; fastest: number | null; average: number | null; slowest: number | null }

// Response times only count checks that were up; a failed check's time isn't a response time.
export function summarize(results: CheckResult[]): ResponseSummary {
  const up = results.filter((r) => r.status === 'UP').map((r) => r.responseTimeMs)
  return {
    total: results.length,
    down: results.length - up.length,
    fastest: up.length ? Math.min(...up) : null,
    average: up.length ? Math.round(up.reduce((sum, ms) => sum + ms, 0) / up.length) : null,
    slowest: up.length ? Math.max(...up) : null,
  }
}
