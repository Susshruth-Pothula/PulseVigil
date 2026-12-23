import { describe, expect, it } from 'vitest'
import type { RegionCheckResult } from '../api/monitors.ts'
import { buildChart as buildRegionChart, nearestIndex, niceMax, regionOrder, summarize, type ChartOptions } from './chartGeometry.ts'

function check(minute: number, status: 'UP' | 'DOWN', responseTimeMs = 100, region = 'local'): RegionCheckResult {
  return {
    region,
    checkedAt: new Date(Date.parse('2026-11-29T12:00:00Z') + minute * 60_000).toISOString(),
    status,
    responseTimeMs,
    statusCode: status === 'UP' ? 200 : null,
    error: status === 'UP' ? null : 'Timed out',
  }
}

function buildChart(results: RegionCheckResult[], width: number, options?: ChartOptions) {
  return buildRegionChart(results, ['local'], width, options)
}

describe('niceMax', () => {
  it('rounds up to 1, 2 or 5 times a power of ten', () => {
    expect(niceMax(0)).toBe(100)
    expect(niceMax(7)).toBe(10)
    expect(niceMax(120)).toBe(200)
    expect(niceMax(200)).toBe(200)
    expect(niceMax(201)).toBe(500)
    expect(niceMax(1079)).toBe(2000)
  })
})

describe('buildChart', () => {
  it('has nothing to draw without checks', () => {
    expect(buildChart([], 600)).toBeNull()
  })

  it('puts the oldest check on the left, whatever order the results come in', () => {
    const layout = buildChart([check(2, 'UP'), check(0, 'UP'), check(1, 'UP')], 600)!

    expect(layout.points.map((p) => p.result.checkedAt)).toEqual([check(0, 'UP'), check(1, 'UP'), check(2, 'UP')].map((c) => c.checkedAt))
    expect(layout.points[0].x).toBe(layout.plot.left)
    expect(layout.points[2].x).toBe(layout.plot.right)
  })

  it('spaces checks by time, not by position', () => {
    const layout = buildChart([check(0, 'UP'), check(1, 'UP'), check(4, 'UP')], 600)!
    const width = layout.plot.right - layout.plot.left

    expect(layout.points[1].x - layout.plot.left).toBeCloseTo(width / 4)
  })

  it('centres a single check', () => {
    const layout = buildChart([check(0, 'UP')], 600)!

    expect(layout.points[0].x).toBe((layout.plot.left + layout.plot.right) / 2)
    expect(layout.xTicks).toHaveLength(1)
  })

  it('scales response times so the slowest up check fits under a round maximum', () => {
    const layout = buildChart([check(0, 'UP', 60), check(1, 'UP', 120)], 600)!

    expect(layout.yTicks.map((t) => t.value)).toEqual([0, 100, 200])
    const height = layout.plot.bottom - layout.plot.top
    expect(layout.points[1].y).toBeCloseTo(layout.plot.bottom - 0.6 * height)
  })

  it('keeps a sensible axis when nothing is up or everything is very fast', () => {
    expect(buildChart([check(0, 'DOWN', 19), check(1, 'DOWN', 3)], 600)!.yTicks.map((t) => t.value)).toEqual([0, 5, 10])
    expect(buildChart([check(0, 'UP', 1), check(1, 'UP', 2)], 600)!.yTicks.map((t) => t.value)).toEqual([0, 5, 10])
  })

  it('leaves down checks off the line and breaks the line around them', () => {
    const layout = buildChart([check(0, 'UP'), check(1, 'UP'), check(2, 'DOWN', 5000), check(3, 'UP'), check(4, 'UP')], 600)!

    expect(layout.points[2].y).toBeNull()
    expect(layout.series[0].segments).toHaveLength(2)
    expect(layout.yTicks[2].value).toBe(100)
  })

  it('breaks the line across a long stretch without checks', () => {
    const checks = [check(0, 'UP'), check(1, 'UP'), check(1201, 'UP'), check(1202, 'UP')]

    expect(buildChart(checks, 600)!.series[0].segments).toHaveLength(1)
    expect(buildChart(checks, 600, { maxGapMs: 3 * 60_000 })!.series[0].segments).toHaveLength(2)
  })

  it('draws a lone up check as a dot instead of losing it', () => {
    const checks = [check(0, 'UP'), check(1, 'UP'), check(600, 'UP'), check(1200, 'DOWN'), check(1201, 'UP')]
    const layout = buildChart(checks, 600, { maxGapMs: 3 * 60_000 })!

    expect(layout.series[0].segments).toHaveLength(1)
    expect(layout.series[0].dots).toHaveLength(2)
    expect(layout.series[0].dots[0].x).toBeCloseTo(layout.points[2].x)
    expect(layout.series[0].dots.length + 2).toBe(layout.points.filter((p) => p.y !== null).length)
  })

  it('keeps axis labels apart and always labels the newest time', () => {
    const checks = [check(0, 'UP'), check(1199, 'UP'), check(1200, 'UP')]
    const layout = buildChart(checks, 600)!

    for (let i = 1; i < layout.xTicks.length; i++) {
      expect(layout.xTicks[i].x - layout.xTicks[i - 1].x).toBeGreaterThanOrEqual(80)
    }
    expect(layout.xTicks[layout.xTicks.length - 1].x).toBe(layout.plot.right)
  })

  it('drops a crowded middle label on a narrow chart', () => {
    const layout = buildChart([check(0, 'UP'), check(10, 'UP')], 200)!

    expect(layout.xTicks.map((t) => t.x)).toEqual([layout.plot.left, layout.plot.right])
  })

  it('gives longer date labels more room on a phone-width chart', () => {
    const twoDays = [check(0, 'UP'), check(60 * 26, 'UP')]

    expect(buildChart(twoDays, 290)!.xTicks).toHaveLength(2)
    expect(buildChart(twoDays, 900)!.xTicks).toHaveLength(3)
  })

  it('adds the date to labels when the range spans more than one day', () => {
    const sameDay = buildChart([check(0, 'UP'), check(60, 'UP')], 600)!
    const twoDays = buildChart([check(0, 'UP'), check(60 * 26, 'UP')], 600)!

    expect(sameDay.xTicks[0].label).toBe(new Date(check(0, 'UP').checkedAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }))
    expect(twoDays.xTicks[0].label).toBe(
      new Date(check(0, 'UP').checkedAt).toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' }),
    )
  })

  it('uses the width it is given', () => {
    expect(buildChart([check(0, 'UP'), check(1, 'UP')], 320)!.plot.right).toBe(320 - 14)
    expect(buildChart([check(0, 'UP'), check(1, 'UP')], 900)!.plot.right).toBe(900 - 14)
  })
})

describe('nearestIndex', () => {
  it('finds the closest point to an x position', () => {
    const layout = buildChart([check(0, 'UP'), check(1, 'UP'), check(2, 'UP')], 600)!
    const middle = layout.points[1]

    expect(nearestIndex(layout.points, middle.x + 3, middle.y!)).toBe(1)
    expect(nearestIndex(layout.points, 0, 0)).toBe(0)
    expect(nearestIndex(layout.points, 10_000, 0)).toBe(2)
  })

  it('picks the region under the pointer when several were checked at the same moment', () => {
    const results = [check(0, 'UP', 40, 'a'), check(0, 'UP', 180, 'b'), check(0, 'DOWN', 5, 'c'), check(1, 'UP', 40, 'a')]
    const { points } = buildRegionChart(results, ['a', 'b', 'c'], 600)!
    const at = (y: number) => points[nearestIndex(points, points[0].x + 1, y)].result.region

    expect(at(points[0].y!)).toBe('a')
    expect(at(points[1].y!)).toBe('b')
    expect(at(points[2].markY)).toBe('c')
  })
})

describe('regions in the chart', () => {
  it('draws one line per region and never joins two regions', () => {
    const results = [0, 1, 2].flatMap((minute) => [check(minute, 'UP', 40, 'near'), check(minute, 'UP', 180, 'far')])
    const { series, points } = buildRegionChart(results, ['near', 'far'], 600)!

    expect(series.map(({ region, segments }) => [region, segments.length])).toEqual([
      ['near', 1],
      ['far', 1],
    ])
    for (const { region, segments } of series) {
      const own = points.filter((point) => point.result.region === region)
      expect(segments[0]).toBe(own.map((p, i) => `${i === 0 ? 'M' : 'L'}${p.x.toFixed(1)},${p.y!.toFixed(1)}`).join(''))
    }
  })

  it('breaks only the line of the region that failed or went quiet', () => {
    const minutes = [0, 1, 2, 3, 4, 5, 6, 7]
    const results = [
      ...minutes.map((minute) => check(minute, 'UP', 40, 'a')),
      ...minutes.map((minute) => check(minute, minute === 3 ? 'DOWN' : 'UP', 90, 'b')),
      ...[0, 1, 6, 7].map((minute) => check(minute, 'UP', 180, 'c')),
    ]
    const { series } = buildRegionChart(results, ['a', 'b', 'c'], 600, { maxGapMs: 3 * 60_000 })!

    expect(series.map(({ segments }) => segments.length)).toEqual([1, 2, 2])
  })

  it('gives failed checks of every region their own row under the plot', () => {
    const { points, plot, height } = buildRegionChart(
      [check(0, 'DOWN', 5, 'a'), check(0, 'DOWN', 5, 'b')],
      ['a', 'b'],
      600,
    )!

    expect(points[0].markY).toBeGreaterThan(plot.bottom)
    expect(points[1].markY).toBeGreaterThan(points[0].markY)
    expect(points[1].markY).toBeLessThan(height)
  })

  it('keeps the configured order and adds regions that only old results know', () => {
    expect(regionOrder(['us', 'eu'], [check(0, 'UP', 1, 'old'), check(0, 'UP', 1, 'eu')])).toEqual(['us', 'eu', 'old'])
  })
})

describe('summarize', () => {
  it('only counts up checks for response times', () => {
    expect(summarize([check(0, 'UP', 100), check(1, 'UP', 300), check(2, 'DOWN', 5000)])).toEqual({
      total: 3,
      down: 1,
      fastest: 100,
      average: 200,
      slowest: 300,
    })
  })

  it('has no response times when nothing was up', () => {
    expect(summarize([check(0, 'DOWN')])).toEqual({ total: 1, down: 1, fastest: null, average: null, slowest: null })
  })
})
