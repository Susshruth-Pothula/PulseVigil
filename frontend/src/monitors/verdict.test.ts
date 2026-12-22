import { describe, expect, it } from 'vitest'
import type { EvaluatedQuorum, MonitorQuorum, QuorumSituation } from '../api/quorum.ts'
import { formatClock } from '../incidents/format.ts'
import { EVALUATED_AT, quorum } from '../test/quorum.ts'
import { overviewOf, quorumStatus, ruleText, verdictOf } from './verdict.ts'

const NOW = Date.parse(EVALUATED_AT)
const startedAt = '2026-11-28T11:40:00Z'
const open = { id: 31, startedAt, resolvedAt: null, open: true }
const resolved = { id: 31, startedAt, resolvedAt: '2026-11-28T11:58:00Z', open: false }

function said(q: MonitorQuorum) {
  const { text, detail, tone } = verdictOf(q, NOW)
  return [text, detail, tone]
}

describe('verdict', () => {
  it('is quiet when every region is up', () => {
    expect(said(quorum(1))).toEqual(['3 of 3 up', null, 'quiet'])
  })

  it('names the failing region when it is below quorum', () => {
    expect(said(quorum(1, ['UP', 'UP', 'DOWN']))).toEqual(['1 of 3 failing', 'ap-south, below quorum', 'split'])
  })

  it('names regions that stopped reporting while the rest is up', () => {
    expect(said(quorum(1, ['UP', 'STALE', 'UP']))).toEqual(['2 of 3 up', 'us-east not reporting', 'quiet'])
  })

  it('names regions that stopped reporting next to a failing one', () => {
    expect(said(quorum(1, ['UP', 'UP', 'UP', 'DOWN', 'STALE']))).toEqual([
      '1 of 5 failing',
      'region-4, below quorum. region-5 not reporting',
      'split',
    ])
  })

  it('needs one vote with one region, and never reads a stale one as up', () => {
    expect(said(quorum(1, ['UP']))).toEqual(['1 of 1 up', null, 'quiet'])
    expect(said(quorum(1, ['DOWN']))).toEqual(['1 of 1 down', 'incident opens at the next check', 'down'])
    expect(said(quorum(1, ['STALE']))).toEqual(['Not enough data', '0 of 1 regions reporting', 'quiet'])
  })

  it('says an incident is open only when it is', () => {
    const states = ['DOWN', 'DOWN', 'UP'] as const
    const inSituation = (situation: QuorumSituation, incident: MonitorQuorum['incident'] = null) =>
      said(quorum(1, [...states], { situation, incident }))

    expect(inSituation('INCIDENT_OPEN', open)).toEqual([
      '2 of 3 down',
      `incident #31 open since ${formatClock(startedAt, NOW)}`,
      'down',
    ])
    expect(inSituation('DOWN_INCIDENT_PENDING')).toEqual(['2 of 3 down', 'incident opens at the next check', 'down'])
    expect(inSituation('DOWN_REOPEN_PENDING', resolved)).toEqual([
      '2 of 3 down',
      'incident #31 reopens at the next check',
      'down',
    ])
    expect(inSituation('DOWN_SUPPRESSED_BY_MAINTENANCE')).toEqual(['2 of 3 down', 'in maintenance, no incident', 'down'])
  })

  it('keeps showing an open incident when too few regions report, without calling them down', () => {
    expect(said(quorum(1, ['DOWN', 'NO_DATA', 'NO_DATA'], { situation: 'INCIDENT_OPEN', incident: open }))).toEqual([
      'Not enough data',
      `incident #31 open since ${formatClock(startedAt, NOW)}`,
      'down',
    ])
  })

  it('says when an incident is about to resolve', () => {
    expect(said(quorum(1, ['UP', 'UP', 'UP'], { situation: 'UP_RESOLVE_PENDING', incident: open }))).toEqual([
      '3 of 3 up',
      'incident #31 resolves at the next check',
      'quiet',
    ])
  })

  it('tells missing data apart from a tie', () => {
    expect(said(quorum(1, ['UP', 'NO_DATA', 'STALE']))).toEqual(['Not enough data', '1 of 3 regions reporting', 'quiet'])
    expect(said(quorum(1, ['UP', 'DOWN']))).toEqual(['No majority', '1 up, 1 down', 'split'])
    expect(said(quorum(1, ['UP', 'UP', 'DOWN', 'DOWN']))).toEqual(['No majority', '2 up, 2 down', 'split'])
    expect(said(quorum(1, ['UP', 'UP', 'STALE', 'NO_DATA']))).toEqual([
      'Not enough data',
      '2 of 4 regions reporting',
      'quiet',
    ])
    expect(quorumStatus(quorum(1, ['UP', 'UP', 'DOWN', 'DOWN']))).toBe('pending')
  })

  it('is just paused when paused', () => {
    expect(said(quorum(1, ['DOWN', 'DOWN', 'DOWN'], { situation: 'PAUSED' }))).toEqual(['Paused', null, 'quiet'])
  })
})

describe('overview', () => {
  it('counts every situation and finds the oldest open incident', () => {
    const all: [QuorumSituation, MonitorQuorum['incident']][] = [
      ['UP', null],
      ['UP', resolved],
      ['UP_RESOLVE_PENDING', { ...open, startedAt: '2026-11-28T11:50:00Z' }],
      ['INCIDENT_OPEN', open],
      ['DOWN_INCIDENT_PENDING', null],
      ['DOWN_REOPEN_PENDING', resolved],
      ['DOWN_SUPPRESSED_BY_MAINTENANCE', null],
      ['NOT_ENOUGH_DATA', null],
      ['PAUSED', null],
    ]
    const monitors = new Map<number, EvaluatedQuorum>(
      all.map(([situation, incident], i) => [
        i,
        { ...quorum(i, ['UP', 'UP', 'UP'], { situation, incident }), evaluatedAt: EVALUATED_AT },
      ]),
    )

    expect(overviewOf({ regions: [], monitors })).toEqual({
      down: 4,
      up: 3,
      paused: 1,
      pending: 1,
      total: 9,
      openIncidents: 2,
      oldestOpenSince: startedAt,
    })
    expect(quorumStatus(quorum(1, ['UP', 'UP', 'UP'], { situation: 'UP_RESOLVE_PENDING' }))).toBe('up')
  })
})

describe('rule', () => {
  it('names the regions and how many have to agree', () => {
    expect(ruleText(['local'])).toBe('Each monitor is checked from local. It counts as down when it fails there.')
    expect(ruleText(['a', 'b'])).toBe('Each monitor is checked from a and b. It counts as down only when both agree.')
    expect(ruleText(['a', 'b', 'c'])).toContain('from a, b and c. It counts as down only when 2 of the 3 agree.')
    expect(ruleText(['a', 'b', 'c', 'd'])).toContain('only when 3 of the 4 agree.')
  })
})
