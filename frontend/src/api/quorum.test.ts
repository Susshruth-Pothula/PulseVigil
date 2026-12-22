import { afterEach, describe, expect, it, vi } from 'vitest'
import { quorum, quorumPage } from '../test/quorum.ts'
import { firstExpiryMs, loadQuorum, type QuorumPage } from './quorum.ts'

afterEach(() => {
  vi.unstubAllGlobals()
})

function serve(answer: (after: number, limit: number) => Response) {
  const fetchMock = vi.fn(async (url: string) => {
    const query = new URL(url, 'http://localhost').searchParams
    return answer(Number(query.get('after')), Number(query.get('limit')))
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function pageOf(total: number, after: number, limit: number): QuorumPage {
  const rest = Array.from({ length: total }, (_, i) => i + 1).filter((id) => id > after)
  const page = rest.slice(0, limit)
  return quorumPage(
    page.map((id) => quorum(id)),
    { nextAfter: rest.length > limit ? page[page.length - 1] : null },
  )
}

describe('loading the quorum', () => {
  it.each([
    [0, 1],
    [100, 1],
    [101, 2],
    [200, 2],
    [201, 3],
    [250, 3],
  ])('loads all %i monitors in %i requests', async (total, requests) => {
    const fetchMock = serve((after, limit) => Response.json(pageOf(total, after, limit)))

    const { monitors } = await loadQuorum()

    expect([...monitors.keys()]).toEqual(Array.from({ length: total }, (_, i) => i + 1))
    expect(fetchMock).toHaveBeenCalledTimes(requests)
  })

  it('fails as a whole when a later page fails', async () => {
    serve((after, limit) =>
      after === 100 ? Response.json({ detail: 'boom' }, { status: 500 }) : Response.json(pageOf(250, after, limit)),
    )
    await expect(loadQuorum()).rejects.toThrow('boom')
  })

  it("fails when the pages don't move forward, instead of stopping halfway", async () => {
    const fetchMock = serve(() => Response.json(quorumPage([quorum(1)], { nextAfter: 100 })))
    await expect(loadQuorum()).rejects.toThrow('same page')
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})

describe('first expiry', () => {
  const evaluatedAt = '2026-11-28T12:00:30Z'
  const snapshot = (...monitors: ReturnType<typeof quorum>[]) => ({
    regions: [],
    monitors: new Map(monitors.map((monitor) => [monitor.monitorId, { ...monitor, evaluatedAt }])),
  })

  it('is when the first vote that still counts runs out, by the clock of the server', () => {
    expect(firstExpiryMs(snapshot(quorum(1), quorum(2, ['DOWN'], { windowMs: 65_000 })))).toBe(35_000)
  })

  it('leaves out votes that no longer count and paused monitors', () => {
    const paused = quorum(2, ['UP'], { situation: 'PAUSED' })
    expect(firstExpiryMs(snapshot(quorum(1, ['STALE', 'NO_DATA']), paused))).toBeNull()
  })
})
