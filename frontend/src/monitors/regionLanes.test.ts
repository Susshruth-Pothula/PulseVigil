import { describe, expect, it } from 'vitest'
import type { RegionCheckResult } from '../api/monitors.ts'
import { buildLanes, LANE_COLUMNS, resultsLimit } from './regionLanes.ts'

const END = Date.parse('2026-11-28T12:00:30Z')
const WINDOW_MS = 125_000

function result(secondsAgo: number, status: 'UP' | 'DOWN' = 'UP', region = 'a'): RegionCheckResult {
  return {
    checkedAt: new Date(END - secondsAgo * 1000).toISOString(),
    region,
    status,
    responseTimeMs: 40,
    statusCode: null,
    error: null,
  }
}

function lanesOf(results: RegionCheckResult[], regions = ['a'], limit = 500, intervalSeconds = 60) {
  return buildLanes({
    results,
    regions,
    intervalSeconds,
    windowMs: 2 * intervalSeconds * 1000 + 5_000,
    evaluatedAt: new Date(END).toISOString(),
    limit,
  })
}

function newest(results: RegionCheckResult[], count: number): string[] {
  return lanesOf(results)
    .lanes[0].cells.slice(-count)
    .map((cell) => cell.state)
}

describe('columns', () => {
  it('puts each result in its interval, newest on the right', () => {
    expect(newest([result(30), result(90, 'DOWN'), result(150)], 4)).toEqual(['none', 'up', 'down', 'up'])
    expect(lanesOf([]).lanes[0].cells).toHaveLength(LANE_COLUMNS)
  })

  it('leaves out the start of an interval and includes its end', () => {
    const { columns, lanes } = lanesOf([result(0), result(60), result(120, 'DOWN')])
    expect(columns.at(-1)).toEqual({ from: END - 60_000, to: END, loaded: true })
    expect(columns[0].from).toBe(END - LANE_COLUMNS * 60_000)
    expect(lanes[0].cells.slice(-3).map((cell) => cell.checks.length)).toEqual([1, 1, 1])
    expect(lanes[0].cells.at(-3)?.state).toBe('down')
  })

  it('counts back from the quorum moment and shows how long the last result still counted', () => {
    expect(newest([result(190), result(250)], 6)).toEqual(['none', 'up', 'up', 'held-up', 'none', 'none'])
    expect(newest([result(190, 'DOWN')], 4)).toEqual(['down', 'held-down', 'none', 'none'])
  })

  it('never moves a result to another interval, however close to the edge it is', () => {
    const results = [result(5), result(59.9, 'DOWN'), result(130)]
    const cells = lanesOf(results).lanes[0].cells.slice(-3)
    expect(cells.map((cell) => cell.checks.length)).toEqual([1, 0, 2])
    expect(cells.map((cell) => cell.state)).toEqual(['up', 'held-up', 'down'])
  })

  it('shows a failed check even when a newer one in the same interval was fine', () => {
    const cell = lanesOf([result(5), result(30, 'DOWN'), result(70)]).lanes[0].cells.at(-1)
    expect(cell).toMatchObject({ state: 'down', failed: 1 })
    expect(cell?.checks).toHaveLength(2)
  })

  it('ignores results from after the quorum moment and before the first column', () => {
    const { lanes, majority } = lanesOf([result(-2, 'DOWN'), result(LANE_COLUMNS * 60 + 300)])
    expect(lanes[0].cells.every((cell) => cell.state === 'none')).toBe(true)
    expect(majority.every((cell) => cell.state === 'none')).toBe(true)
  })

  it("doesn't call an interval up when part of it wasn't loaded", () => {
    const { columns, lanes, majority } = lanesOf([result(30), result(90)], ['a'], 2)
    expect(columns.slice(-2).map((column) => column.loaded)).toEqual([false, true])
    expect(lanes[0].cells.slice(-2).map((cell) => cell.state)).toEqual(['none', 'up'])
    expect(majority.at(-3)).toMatchObject({ state: 'none', loaded: false })
  })
})

describe('majority', () => {
  function majority(...states: ('UP' | 'DOWN' | null)[]) {
    const regions = states.map((_, i) => `r${i}`)
    const results = states.flatMap((state, i) => (state ? [result(30, state, regions[i])] : []))
    return lanesOf(results, regions).majority.at(-1)?.state
  }

  it('needs more than half of all regions, not just of those that reported', () => {
    expect(majority('UP')).toBe('up')
    expect(majority('DOWN')).toBe('down')
    expect(majority(null)).toBe('none')
    expect(majority('DOWN', 'UP')).toBe('none')
    expect(majority('DOWN', 'DOWN')).toBe('down')
    expect(majority('DOWN', 'DOWN', 'UP')).toBe('down')
    expect(majority('DOWN', 'UP', 'UP')).toBe('up')
    expect(majority('DOWN', null, null)).toBe('none')
    expect(majority('UP', null, null)).toBe('none')
    expect(majority('DOWN', 'DOWN', 'UP', 'UP')).toBe('none')
    expect(majority('DOWN', 'DOWN', 'DOWN', 'UP')).toBe('down')
  })

  it('keeps counting the last result until the window ends, like the backend', () => {
    const states = (secondsAgo: number) =>
      lanesOf([result(secondsAgo)])
        .majority.slice(-3)
        .map((cell) => cell.state)
    expect(states(124.9)).toEqual(['up', 'up', 'up'])
    expect(states(125)).toEqual(['up', 'up', 'none'])
  })

  it("doesn't join failures that never counted at the same moment", () => {
    const results = [
      result(5, 'UP', 'a'),
      result(50, 'DOWN', 'a'),
      result(5, 'UP', 'b'),
      result(65, 'DOWN', 'b'),
      result(5, 'UP', 'c'),
      result(65, 'UP', 'c'),
    ]
    const line = lanesOf(results, ['a', 'b', 'c']).majority.slice(-2)
    expect(line.map((cell) => cell.state)).toEqual(['none', 'up'])
  })

  it('ignores regions that are not set up anymore', () => {
    const { lanes, majority: line } = lanesOf([result(30, 'DOWN', 'old')], ['a'])
    expect(lanes).toHaveLength(1)
    expect(line.at(-1)).toMatchObject({ state: 'none', up: 0, down: 0 })
  })

  it('gives what the backend rule gives at the end of every interval', () => {
    let seed = 7
    const random = () => {
      seed = (seed * 48271) % 2147483647
      return seed / 2147483647
    }
    const seen = new Set<string>()
    for (let round = 0; round < 200; round++) {
      const regions = ['a', 'b', 'c', 'd'].slice(0, 1 + (round % 4))
      const phase = random() * 60
      const results = regions.flatMap((region) => {
        let failing = false
        return Array.from({ length: 34 }, (_, check) => {
          if (random() < 0.15) failing = !failing
          return result(check * 60 + phase - random(), failing ? 'DOWN' : 'UP', region)
        }).filter(() => random() > 0.1)
      })
      const { columns, majority: line } = lanesOf(results, regions)

      line.forEach((cell, i) => {
        const latest = new Map<string, RegionCheckResult>()
        for (const vote of results) {
          const time = Date.parse(vote.checkedAt)
          if (time > columns[i].to || time <= columns[i].to - WINDOW_MS) continue
          const previous = latest.get(vote.region)
          if (!previous || time > Date.parse(previous.checkedAt)) latest.set(vote.region, vote)
        }
        const votes = [...latest.values()].map((vote) => vote.status)
        const down = votes.filter((status) => status === 'DOWN').length
        const up = votes.length - down
        const required = Math.floor(regions.length / 2) + 1
        const expected = down >= required ? 'down' : up >= required ? 'up' : 'none'
        expect(cell).toMatchObject({ state: expected, up, down })
        seen.add(expected)
      })
    }
    expect([...seen].sort()).toEqual(['down', 'none', 'up'])
  })
})

describe('results limit', () => {
  it('asks for more when more intervals are shown', () => {
    expect(resultsLimit(3, 40)).toBe(132)
    const { columns, lanes } = buildLanes({
      results: [result(39.5 * 60)],
      regions: ['a'],
      intervalSeconds: 60,
      windowMs: WINDOW_MS,
      evaluatedAt: new Date(END).toISOString(),
      limit: 200,
      columnCount: 40,
    })
    expect(columns).toHaveLength(40)
    expect(columns.at(-1)?.to).toBe(END)
    expect(lanes[0].cells[0].state).toBe('up')
  })

  it('asks for enough checks to judge the oldest interval, up to what the server allows', () => {
    expect([0, 1, 3, 14, 15].map((count) => resultsLimit(count))).toEqual([34, 34, 102, 476, 500])

    const longestWindow = 4
    const results = Array.from({ length: resultsLimit(1) }, (_, check) => result(check * 30))
    const { columns, majority: line } = buildLanes({
      results,
      regions: ['a'],
      intervalSeconds: 30,
      windowMs: longestWindow * 30_000,
      evaluatedAt: new Date(END).toISOString(),
      limit: resultsLimit(1),
    })
    expect(columns[0].loaded).toBe(true)
    expect(line[0]).toMatchObject({ state: 'up', loaded: true })
  })
})
