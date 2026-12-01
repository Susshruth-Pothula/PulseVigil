import { describe, expect, it } from 'vitest'
import { formatDuration, incidentDuration, regionsText, reopenText } from './format.ts'

const MINUTE = 60_000

describe('incident formatting', () => {
  it('formats durations', () => {
    expect(formatDuration(20_000)).toBe('under a minute')
    expect(formatDuration(12 * MINUTE)).toBe('12 min')
    expect(formatDuration(60 * MINUTE)).toBe('1 h')
    expect(formatDuration(185 * MINUTE)).toBe('3 h 5 min')
    expect(formatDuration(24 * 60 * MINUTE)).toBe('1 d')
    expect(formatDuration(52 * 60 * MINUTE)).toBe('2 d 4 h')
    expect(formatDuration(-5000)).toBe('under a minute')
  })

  it('measures an open incident up to now and a resolved one up to its end', () => {
    const start = '2026-12-01T10:00:00Z'
    expect(incidentDuration(start, '2026-12-01T10:25:00Z')).toBe('25 min')
    expect(incidentDuration(start, null, Date.parse('2026-12-01T11:30:00Z'))).toBe('1 h 30 min')
  })

  it('describes the regions and reopens', () => {
    expect(regionsText(2, 2)).toBe('down in 2 regions, 2 needed to confirm')
    expect(regionsText(1, 1)).toBe('down in 1 region, 1 needed to confirm')
    expect(reopenText(0)).toBeNull()
    expect(reopenText(1)).toBe('went down again once after recovering')
    expect(reopenText(3)).toBe('went down again 3 times after recovering')
  })
})
