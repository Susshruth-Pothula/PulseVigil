import { describe, expect, it } from 'vitest'
import type { EvaluatedQuorum, MonitorQuorum, VoteState } from '../api/quorum.ts'
import { formatMoment } from '../incidents/format.ts'
import { EVALUATED_AT, quorum } from '../test/quorum.ts'
import { explain } from './explain.ts'
import type { Run, RunStart } from './regionRuns.ts'

const NOW = Date.parse(EVALUATED_AT)
const FIRST = '2026-11-28T11:50:58Z'
const SECOND = '2026-11-28T11:52:30Z'
const OPENED = '2026-11-28T11:52:35Z'
const open = { id: 31, startedAt: OPENED, resolvedAt: null, open: true }
const t = (iso: string) => formatMoment(iso, NOW)

function failing(since: string, start: RunStart = 'exact'): Run {
  return { status: 'DOWN', since, checks: 4, start }
}

function said(
  states: VoteState[],
  overrides: Partial<MonitorQuorum> = {},
  runs: [string, Run][] = [
    ['eu-central', failing(FIRST)],
    ['us-east', failing(SECOND)],
  ],
  reopenedAt: string | null = null,
) {
  const evaluated: EvaluatedQuorum = { ...quorum(1, states, overrides), evaluatedAt: EVALUATED_AT }
  return explain(evaluated, new Map(runs), reopenedAt, NOW)
}

describe('explanation', () => {
  it('keeps the start of each failure apart from when the incident opened', () => {
    expect(said(['DOWN', 'DOWN', 'UP'], { situation: 'INCIDENT_OPEN', incident: open })).toBe(
      `eu-central has failed since ${t(FIRST)} and us-east since ${t(SECOND)}. ` +
        `That's 2 of 3 and it takes 2, so it counts as down. Incident #31 opened at ${t(OPENED)}. ap-south sees it up.`,
    )
  })

  it('says when an incident reopened', () => {
    const text = said(['DOWN', 'DOWN', 'UP'], { situation: 'INCIDENT_OPEN', incident: open }, undefined, SECOND)
    expect(text).toContain(`Incident #31 opened at ${t(OPENED)} and last reopened at ${t(SECOND)}.`)
  })

  it('never makes a run sound more certain than it is', () => {
    expect(said(['DOWN', 'UP', 'UP'], {}, [['eu-central', failing(FIRST, 'at-least')]])).toContain(
      `eu-central has failed since at least ${t(FIRST)}.`,
    )
    expect(said(['DOWN', 'UP', 'UP'], {}, [['eu-central', failing(FIRST, 'after-gap')]])).toContain(
      `eu-central has failed since ${t(FIRST)}, its first result after a gap.`,
    )
    expect(said(['DOWN', 'UP', 'UP'], {}, [])).toContain(`since at least ${t('2026-11-28T12:00:00Z')}.`)
  })

  it('says why one failing region is not enough', () => {
    expect(said(['DOWN', 'UP', 'UP'])).toBe(
      `eu-central has failed since ${t(FIRST)}. That's 1 of 3 and it takes 2, so it still counts as up. us-east and ap-south see it up.`,
    )
  })

  it("doesn't claim an incident before there is one", () => {
    expect(said(['DOWN', 'DOWN', 'UP'])).toContain("No incident is open yet, the next check opens one if it's still down.")
    expect(said(['DOWN', 'DOWN', 'UP'], { situation: 'DOWN_SUPPRESSED_BY_MAINTENANCE' })).toContain(
      "It's in a maintenance window, so no incident opens.",
    )
    expect(
      said(['DOWN', 'DOWN', 'UP'], {
        situation: 'DOWN_REOPEN_PENDING',
        incident: { ...open, open: false, resolvedAt: SECOND },
      }),
    ).toContain('Incident #31 resolved a short while ago, the next check reopens it')
  })

  it('explains an up monitor', () => {
    expect(said(['UP', 'UP', 'UP'])).toBe('All 3 regions see it up.')
    expect(said(['UP', 'UP'])).toBe('Both regions see it up.')
    expect(said(['UP'])).toBe('eu-central sees it up.')
    expect(said(['UP', 'STALE', 'UP'])).toBe("eu-central and ap-south see it up. us-east isn't reporting.")
    expect(said(['UP', 'UP', 'UP'], { situation: 'UP_RESOLVE_PENDING', incident: open })).toBe(
      'All 3 regions see it up. Incident #31 is still open, the next check resolves it if the monitor stays up.',
    )
  })

  it('says when there is no majority either way', () => {
    expect(said(['UP', 'STALE', 'NO_DATA'])).toBe(
      "Only 1 of 3 regions reported recently and it takes 2 to decide. eu-central sees it up. us-east and ap-south aren't reporting.",
    )
    expect(said(['DOWN', 'DOWN', 'UP', 'UP'])).toMatch(/^It takes 3 of 4 regions to agree and neither side has that many\./)
    expect(said(['DOWN', 'NO_DATA', 'NO_DATA'], { situation: 'INCIDENT_OPEN', incident: open })).toMatch(
      /^Only 1 of 3 .* Incident #31 opened at .* It stays open until most regions see the monitor up again\.$/,
    )
  })

  it('works with a single region and a paused monitor', () => {
    expect(said(['DOWN'])).toMatch(/^eu-central has failed since .*\. It's the only region, so the monitor counts as down\./)
    expect(said(['UP', 'UP', 'UP'], { situation: 'PAUSED' })).toBe("Checks are paused, so there's no verdict.")
    expect(said(['DOWN', 'DOWN', 'UP'], { situation: 'PAUSED', incident: open })).toBe(
      "Checks are paused, so there's no verdict. Incident #31 is still open.",
    )
  })
})
