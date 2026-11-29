import { describe, expect, it } from 'vitest'
import type { CheckResult } from '../api/monitors.ts'
import { buildChart, nearestIndex, niceMax, summarize } from './chartGeometry.ts'

function check(minute: number, status: 'UP' | 'DOWN', responseTimeMs = 100): CheckResult {
  return {
    checkedAt: new Date(Date.parse('2026-11-29T12:00:00Z') + minute * 60_000).toISOString(),
    status,
    responseTimeMs,
    statusCode: status === 'UP' ? 200 : null,
    error: status === 'UP' ? null : 'Timed out',
  }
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
    // 120 of 200 ms is 60% of the plot height up from the bottom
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
    expect(layout.segments).toHaveLength(2)
    // the 5000 ms timeout doesn't stretch the scale
    expect(layout.yTicks[2].value).toBe(100)
  })

  it('breaks the line across a long stretch without checks', () => {
    // checks every minute, then nothing for 20 hours (the checker was off), then more checks
    const checks = [check(0, 'UP'), check(1, 'UP'), check(1201, 'UP'), check(1202, 'UP')]

    expect(buildChart(checks, 600)!.segments).toHaveLength(1)
    expect(buildChart(checks, 600, { maxGapMs: 3 * 60_000 })!.segments).toHaveLength(2)
  })

  it('draws a lone up check as a dot instead of losing it', () => {
    // one check on its own between two long gaps, and one right after a down check
    const checks = [check(0, 'UP'), check(1, 'UP'), check(600, 'UP'), check(1200, 'DOWN'), check(1201, 'UP')]
    const layout = buildChart(checks, 600, { maxGapMs: 3 * 60_000 })!

    expect(layout.segments).toHaveLength(1)
    expect(layout.dots).toHaveLength(2)
    expect(layout.dots[0].x).toBeCloseTo(layout.points[2].x)
    // every up check is drawn: 2 in the line + 2 dots
    expect(layout.dots.length + 2).toBe(layout.points.filter((p) => p.y !== null).length)
  })

  it('keeps axis labels apart and always labels the newest time', () => {
    // most checks are recent, so a middle label by position would sit on top of the last one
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

    // 290 px wide, like a phone: the middle date label would collide, so only the two ends stay
    expect(buildChart(twoDays, 290)!.xTicks).toHaveLength(2)
    // wide enough on a desktop for all three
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
    const middle = layout.points[1].x

    expect(nearestIndex(layout.points, middle + 3)).toBe(1)
    expect(nearestIndex(layout.points, 0)).toBe(0)
    expect(nearestIndex(layout.points, 10_000)).toBe(2)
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
