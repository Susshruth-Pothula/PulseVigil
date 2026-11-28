import { describe, expect, it } from 'vitest'
import type { CheckResult, Monitor } from '../api/monitors.ts'
import { countByStatus, formatInterval, mapWithLimit, statusOf, successRate } from './status.ts'

function monitor(overrides: Partial<Monitor> = {}): Monitor {
  return {
    id: 1,
    name: 'Example',
    type: 'HTTP',
    target: 'https://example.com',
    intervalSeconds: 60,
    timeoutMs: 5000,
    expectedStatus: null,
    enabled: true,
    createdAt: '2026-11-28T10:00:00Z',
    updatedAt: '2026-11-28T10:00:00Z',
    ...overrides,
  }
}

function result(status: 'UP' | 'DOWN', checkedAt = '2026-11-28T12:00:00Z'): CheckResult {
  return { checkedAt, status, responseTimeMs: 100, statusCode: status === 'UP' ? 200 : null, error: null }
}

describe('statusOf', () => {
  it('uses the newest result', () => {
    expect(statusOf({ monitor: monitor(), results: [result('UP'), result('DOWN')] })).toBe('up')
    expect(statusOf({ monitor: monitor(), results: [result('DOWN'), result('UP')] })).toBe('down')
  })

  it('is paused when the monitor is disabled, whatever the results say', () => {
    expect(statusOf({ monitor: monitor({ enabled: false }), results: [result('UP')] })).toBe('paused')
    expect(statusOf({ monitor: monitor({ enabled: false }), results: null })).toBe('paused')
  })

  it('is pending before the first check and unknown when results failed to load', () => {
    expect(statusOf({ monitor: monitor(), results: [] })).toBe('pending')
    expect(statusOf({ monitor: monitor(), results: null })).toBe('unknown')
  })
})

describe('successRate', () => {
  it('is the share of checks that were up, to one decimal', () => {
    expect(successRate([result('UP'), result('UP'), result('DOWN')])).toBe(66.7)
    expect(successRate([result('UP')])).toBe(100)
    expect(successRate([result('DOWN')])).toBe(0)
  })

  it('has no value without checks', () => {
    expect(successRate([])).toBeNull()
    expect(successRate(null)).toBeNull()
  })
})

describe('countByStatus', () => {
  it('counts every status, including unknown', () => {
    const counts = countByStatus([
      { monitor: monitor(), results: [result('UP')] },
      { monitor: monitor(), results: [result('UP')] },
      { monitor: monitor(), results: [result('DOWN')] },
      { monitor: monitor({ enabled: false }), results: [] },
      { monitor: monitor(), results: [] },
      { monitor: monitor(), results: null },
    ])

    expect(counts).toEqual({ up: 2, down: 1, paused: 1, pending: 1, unknown: 1 })
  })
})

describe('formatInterval', () => {
  it('uses the largest whole unit', () => {
    expect(formatInterval(30)).toBe('30s')
    expect(formatInterval(90)).toBe('90s')
    expect(formatInterval(300)).toBe('5 min')
    expect(formatInterval(7200)).toBe('2 h')
  })
})

describe('mapWithLimit', () => {
  it('never runs more than the limit at once and keeps the order', async () => {
    let running = 0
    let mostAtOnce = 0
    const output = await mapWithLimit([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 3, async (n) => {
      running++
      mostAtOnce = Math.max(mostAtOnce, running)
      await new Promise((resolve) => setTimeout(resolve, 5))
      running--
      return n * 10
    })

    expect(mostAtOnce).toBe(3)
    expect(output).toEqual([10, 20, 30, 40, 50, 60, 70, 80, 90, 100])
  })

  it('handles an empty list', async () => {
    await expect(mapWithLimit([], 4, async (n: number) => n)).resolves.toEqual([])
  })
})
