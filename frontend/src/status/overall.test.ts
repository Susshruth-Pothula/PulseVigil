import { describe, expect, it } from 'vitest'
import type { PublicService, PublicStatus } from '../api/status.ts'
import { dayLevel, daysSummary, overallText } from './overall.ts'

function status(overall: PublicStatus['overall'], states: PublicService['status'][] = []): PublicStatus {
  return {
    title: 'Status',
    overall,
    updatedAt: '2026-12-07T12:00:00Z',
    monitors: states.map((state, i) => ({ name: `m${i}`, status: state, uptime90d: null, days: [] })),
    maintenance: [],
    incidents: [],
  }
}

describe('status page texts', () => {
  it('has a banner for every overall state', () => {
    expect(overallText(status('NONE'))).toBe('No services are listed yet')
    expect(overallText(status('MAJOR_OUTAGE'))).toBe('Major outage')
    expect(overallText(status('PARTIAL_OUTAGE'))).toBe('Partial outage')
    expect(overallText(status('NO_DATA'))).toBe('Some services have no recent data')
    expect(overallText(status('OPERATIONAL'))).toBe('All systems operational')
  })

  it('says whether all or only some services are in maintenance', () => {
    expect(overallText(status('MAINTENANCE', ['MAINTENANCE', 'MAINTENANCE']))).toBe('All services are under maintenance')
    expect(overallText(status('MAINTENANCE', ['MAINTENANCE', 'OPERATIONAL']))).toBe('Maintenance on some services')
  })

  it('colours a day by its uptime', () => {
    expect(dayLevel(null)).toBe('none')
    expect(dayLevel(100)).toBe('full')
    expect(dayLevel(99.999)).toBe('minor')
    expect(dayLevel(99)).toBe('minor')
    expect(dayLevel(98.999)).toBe('major')
    expect(dayLevel(0)).toBe('major')
  })

  it('sums up the days for screen readers', () => {
    expect(daysSummary([{ uptime: 100 }, { uptime: 99.5 }, { uptime: 100 }])).toBe(
      'Last 3 days: 2 fully up, 1 with downtime',
    )
    expect(daysSummary([{ uptime: null }, { uptime: 100 }])).toBe('Last 2 days: 1 fully up, 0 with downtime, 1 without data')
  })
})
