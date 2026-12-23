import type { CheckResult, RegionCheckResult } from '../api/monitors.ts'

export type ChartPoint = {
  x: number
  y: number | null
  markY: number
  result: RegionCheckResult
}

export type ChartSeries = { region: string; segments: string[]; dots: { x: number; y: number }[] }

export type ChartLayout = {
  width: number
  height: number
  plot: { left: number; right: number; top: number; bottom: number }
  points: ChartPoint[]
  series: ChartSeries[]
  yTicks: { value: number; y: number }[]
  xTicks: { label: string; x: number }[]
}

const MARGIN = { left: 52, right: 14, top: 12, bottom: 28 }
export const FAILED_ROW = 6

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

export const MIN_TICK_GAP = 80
export const MIN_DATE_TICK_GAP = 130
const MIN_AXIS_MS = 10

export type ChartOptions = {
  height?: number
  maxGapMs?: number
}

export function regionOrder(configured: string[], results: RegionCheckResult[]): string[] {
  const found = new Set(results.map((result) => result.region))
  const others = [...found].filter((region) => !configured.includes(region)).sort()
  return [...configured, ...others]
}

export function buildChart(
  results: RegionCheckResult[],
  regions: string[],
  width: number,
  options: ChartOptions = {},
): ChartLayout | null {
  const height = options.height ?? 220
  const maxGapMs = options.maxGapMs ?? Infinity
  if (results.length === 0) return null

  const oldestFirst = [...results].sort((a, b) => Date.parse(a.checkedAt) - Date.parse(b.checkedAt))
  const plot = {
    left: MARGIN.left,
    right: Math.max(MARGIN.left + 1, width - MARGIN.right),
    top: MARGIN.top,
    bottom: height - MARGIN.bottom - regions.length * FAILED_ROW,
  }
  const plotWidth = plot.right - plot.left
  const plotHeight = plot.bottom - plot.top

  const first = Date.parse(oldestFirst[0].checkedAt)
  const last = Date.parse(oldestFirst[oldestFirst.length - 1].checkedAt)
  const span = last - first
  const xOf = (iso: string) => (span === 0 ? plot.left + plotWidth / 2 : plot.left + ((Date.parse(iso) - first) / span) * plotWidth)

  const upTimes = oldestFirst.filter((r) => r.status === 'UP').map((r) => r.responseTimeMs)
  const maxMs = niceMax(Math.max(MIN_AXIS_MS, ...upTimes))
  const yOf = (ms: number) => plot.bottom - (ms / maxMs) * plotHeight

  const points: ChartPoint[] = oldestFirst.map((result) => ({
    x: xOf(result.checkedAt),
    y: result.status === 'UP' ? yOf(result.responseTimeMs) : null,
    markY: plot.bottom + (regions.indexOf(result.region) + 0.5) * FAILED_ROW,
    result,
  }))

  const series = regions.map((region) =>
    seriesOf(
      region,
      points.filter((point) => point.result.region === region),
      maxGapMs,
    ),
  )

  const yTicks = [0, maxMs / 2, maxMs].map((value) => ({ value, y: yOf(value) }))

  const crossesDays = new Date(first).toDateString() !== new Date(last).toDateString()
  const label = (ms: number) => (crossesDays ? formatDateTime(ms) : formatTime(new Date(ms).toISOString()))
  const tickGap = crossesDays ? MIN_DATE_TICK_GAP : MIN_TICK_GAP
  const tickTimes = span === 0 ? [first] : [first, first + span / 2, last]
  const xTicks: { label: string; x: number }[] = []
  for (const ms of tickTimes) {
    const x = span === 0 ? plot.left + plotWidth / 2 : plot.left + ((ms - first) / span) * plotWidth
    const isLast = ms === last && span !== 0
    if (isLast) {
      while (xTicks.length > 0 && x - xTicks[xTicks.length - 1].x < tickGap) xTicks.pop()
    } else if (xTicks.length > 0 && x - xTicks[xTicks.length - 1].x < tickGap) {
      continue
    }
    xTicks.push({ label: label(ms), x })
  }

  return { width, height, plot, points, series, yTicks, xTicks }
}

function seriesOf(region: string, points: ChartPoint[], maxGapMs: number): ChartSeries {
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

  return {
    region,
    segments: runs
      .filter((r) => r.length > 1)
      .map((r) => r.map((p, i) => `${i === 0 ? 'M' : 'L'}${p.x.toFixed(1)},${p.y.toFixed(1)}`).join('')),
    dots: runs.filter((r) => r.length === 1).map((r) => r[0]),
  }
}

const SAME_MOMENT_PX = 3

export function nearestIndex(points: ChartPoint[], x: number, y: number): number {
  const closest = Math.min(...points.map((point) => Math.abs(point.x - x)))
  let best = -1
  let bestDistance = Number.POSITIVE_INFINITY
  points.forEach((point, i) => {
    if (Math.abs(point.x - x) > closest + SAME_MOMENT_PX) return
    const distance = Math.abs((point.y ?? point.markY) - y)
    if (distance < bestDistance) {
      best = i
      bestDistance = distance
    }
  })
  return best
}

export type ResponseSummary = { total: number; down: number; fastest: number | null; average: number | null; slowest: number | null }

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
