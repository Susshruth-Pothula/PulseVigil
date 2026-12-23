import { describe, expect, it } from 'vitest'
import type { RegionCheckResult } from '../api/monitors.ts'
import type { RegionVote } from '../api/quorum.ts'
import { currentRun, resultsUntil, withVotes } from './regionRuns.ts'

const END = Date.parse('2026-11-28T12:00:30Z')
const WINDOW_MS = 125_000

function at(secondsAgo: number): string {
  return new Date(END - secondsAgo * 1000).toISOString()
}

function result(secondsAgo: number, status: 'UP' | 'DOWN' = 'UP', region = 'a'): RegionCheckResult {
  return { checkedAt: at(secondsAgo), region, status, responseTimeMs: 40, statusCode: null, error: null }
}

function runOf(...results: RegionCheckResult[]) {
  return currentRun(results, 'a', WINDOW_MS)
}

describe('current run', () => {
  it('starts at the first result of the run when the one before it was different', () => {
    expect(runOf(result(10, 'DOWN'), result(70, 'DOWN'), result(130))).toEqual({
      status: 'DOWN',
      since: at(70),
      checks: 2,
      start: 'exact',
    })
  })

  it('ends at a recovery, even when it failed before that too', () => {
    expect(runOf(result(10, 'DOWN'), result(70), result(130, 'DOWN'), result(190, 'DOWN'))).toEqual({
      status: 'DOWN',
      since: at(10),
      checks: 1,
      start: 'exact',
    })
  })

  it('only says at least when the run goes back to the oldest loaded result', () => {
    expect(runOf(result(10, 'DOWN'), result(70, 'DOWN'))).toMatchObject({ since: at(70), checks: 2, start: 'at-least' })
    expect(runOf(result(10))).toMatchObject({ since: at(10), checks: 1, start: 'at-least' })
  })

  it('carries on over one missed check but not over a gap as long as the vote window', () => {
    expect(runOf(result(10, 'DOWN'), result(134.9, 'DOWN'), result(190))).toMatchObject({ since: at(134.9), start: 'exact' })
    expect(runOf(result(10, 'DOWN'), result(135, 'DOWN'), result(190))).toMatchObject({
      since: at(10),
      checks: 1,
      start: 'after-gap',
    })
  })

  it("doesn't know when a run started that began somewhere in a gap", () => {
    expect(runOf(result(10, 'DOWN'), result(70, 'DOWN'), result(400))).toMatchObject({ since: at(70), start: 'after-gap' })
  })

  it('looks at one region only, in any order', () => {
    const results = [result(130), result(10, 'DOWN'), result(5, 'UP', 'b'), result(70, 'DOWN')]
    expect(runOf(...results)).toMatchObject({ status: 'DOWN', since: at(70), checks: 2 })
    expect(currentRun(results, 'c', WINDOW_MS)).toBeNull()
  })
})

describe('results at the quorum moment', () => {
  function vote(secondsAgo: number, status: 'UP' | 'DOWN', region = 'a'): RegionVote {
    return { region, state: status, checkedAt: at(secondsAgo), status, responseTimeMs: 7, statusCode: 503, error: 'Nope' }
  }

  it('adds votes that were not loaded yet and leaves out results from after it', () => {
    const all = withVotes([result(-3), result(70)], [vote(10, 'DOWN'), vote(70, 'UP')])
    expect(all).toHaveLength(3)
    const known = resultsUntil(all, at(0))
    expect(known.map(({ checkedAt, status }) => [checkedAt, status])).toEqual([
      [at(10), 'DOWN'],
      [at(70), 'UP'],
    ])
    expect(known[0]).toMatchObject({ region: 'a', responseTimeMs: 7, statusCode: 503, error: 'Nope' })
  })

  it("doesn't add a vote older than what was loaded, because more may be missing there", () => {
    expect(withVotes([result(10, 'UP', 'b')], [vote(200, 'DOWN')])).toHaveLength(1)
  })
})
