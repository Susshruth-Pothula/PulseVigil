import { act, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import type { CheckResult, Monitor } from '../api/monitors.ts'
import { LIVE_BACKSTOP_MS, MIN_RELOAD_GAP_MS, REFRESH_MS } from '../live/useRefreshLoop.ts'
import { FakeWebSocket } from '../test/fakeSocket.ts'
import { gate, inMinutes, mockApi, saveSession } from '../test/mockApi.ts'
import { QUORUM_URL, quorum, quorumPage } from '../test/quorum.ts'

const viewer = { username: 'viewer1', roles: ['VIEWER'] }

function monitor(id: number, name = `Monitor ${id}`): Monitor {
  return {
    id,
    name,
    type: 'HTTP',
    target: `https://m${id}.example.com`,
    intervalSeconds: 60,
    timeoutMs: 5000,
    expectedStatus: null,
    enabled: true,
    createdAt: '2026-11-28T10:00:00Z',
    updatedAt: '2026-11-28T10:00:00Z',
    onStatusPage: false,
    inMaintenance: false,
  }
}

function result(status: 'UP' | 'DOWN', responseTimeMs: number): CheckResult[] {
  return [
    {
      checkedAt: '2026-11-28T12:00:00Z',
      status,
      responseTimeMs,
      statusCode: status === 'UP' ? 200 : null,
      error: status === 'UP' ? null : 'Connection refused',
    },
  ]
}

const listResults = (id: number) => `GET /api/monitors/${id}/results?limit=34`
const detailResults = (id: number) => `GET /api/monitors/${id}/results?limit=200`

function renderAt(path: string) {
  saveSession('t', inMinutes(30))
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

function calls(fetchMock: ReturnType<typeof mockApi>, key: string): number {
  return fetchMock.mock.calls.filter(([url, init]) => `${init?.method ?? 'GET'} ${String(url)}` === key).length
}

function row(name: string): HTMLElement {
  return screen.getByText(name).closest('tr')!
}

async function goLive() {
  await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1))
  act(() => FakeWebSocket.latest().accept())
}

function send(message: unknown) {
  act(() => FakeWebSocket.latest().receive(message))
}

async function wait(ms: number) {
  await act(() => vi.advanceTimersByTimeAsync(ms))
}

describe('monitor list, live', () => {
  function listApi(times: Record<number, number[]> = { 1: [100], 2: [200] }) {
    const next = (id: number) => {
      const list = times[id]
      return list.length > 1 ? list.shift()! : list[0]
    }
    return mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1, 'API'), monitor(2, 'Shop')]),
      [listResults(1)]: () => Response.json(result('UP', next(1))),
      [listResults(2)]: () => Response.json(result('UP', next(2))),
    })
  }

  it('reloads everything once it goes live, to catch up on what it missed', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(1)

    await goLive()
    await wait(MIN_RELOAD_GAP_MS)

    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))
  })

  it('a new check result fetches only that monitor again', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi({ 1: [100, 345], 2: [200] })
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))
    const before = calls(fetchMock, listResults(2))

    send({ type: 'check.result', monitorId: 1 })
    await wait(MIN_RELOAD_GAP_MS)

    await waitFor(() => expect(row('API')).toHaveTextContent('345 ms'))
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(2)
    expect(calls(fetchMock, listResults(2))).toBe(before)
  })

  it('a burst of check results is one request per monitor', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))
    const before = [calls(fetchMock, listResults(1)), calls(fetchMock, listResults(2))]

    for (let i = 0; i < 10; i++) {
      send({ type: 'check.result', monitorId: 1 })
      send({ type: 'check.result', monitorId: 2 })
    }
    await wait(MIN_RELOAD_GAP_MS * 3)

    expect(calls(fetchMock, listResults(1))).toBe(before[0] + 1)
    expect(calls(fetchMock, listResults(2))).toBe(before[1] + 1)
  })

  it('ignores check results for monitors it does not show', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)

    send({ type: 'check.result', monitorId: 99 })
    await wait(MIN_RELOAD_GAP_MS * 2)

    expect(calls(fetchMock, listResults(99))).toBe(0)
  })

  it('monitor changes reload the list, at most once a second', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))

    for (let i = 0; i < 10; i++) {
      send({ type: 'monitor.changed', monitorId: 3, change: 'CREATED' })
    }
    await wait(MIN_RELOAD_GAP_MS * 3)

    expect(calls(fetchMock, 'GET /api/monitors')).toBe(3)
  })

  it('an incident change reloads the quorum, not every monitor', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)
    const before = [calls(fetchMock, QUORUM_URL), calls(fetchMock, 'GET /api/monitors')]

    send({ type: 'incident.changed', incidentId: 4, monitorId: 1, change: 'OPENED' })
    await wait(MIN_RELOAD_GAP_MS * 2)

    expect(calls(fetchMock, QUORUM_URL)).toBe(before[0] + 1)
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(before[1])
  })

  it('a burst of check results reloads the quorum once, so the verdicts follow', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let state: 'UP' | 'DOWN' = 'UP'
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1, 'API')]),
      [QUORUM_URL]: () => Response.json(quorumPage([quorum(1, [state])], { regions: ['local'] })),
      [listResults(1)]: () => Response.json([]),
    })
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(row('API')).toHaveTextContent('1 of 1 up')
    const before = calls(fetchMock, QUORUM_URL)

    state = 'DOWN'
    for (let i = 0; i < 10; i++) send({ type: 'check.result', monitorId: 1 })
    await wait(MIN_RELOAD_GAP_MS * 2)

    await waitFor(() => expect(row('API')).toHaveTextContent('1 of 1 down'))
    expect(calls(fetchMock, QUORUM_URL)).toBe(before + 1)
  })

  it('never has two quorum requests at once, however many messages arrive', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let running = 0
    let most = 0
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1, 'API')]),
      [QUORUM_URL]: async () => {
        running += 1
        most = Math.max(most, running)
        await new Promise((resolve) => setTimeout(resolve, 2_500))
        running -= 1
        return Response.json(quorumPage([quorum(1, ['UP'])], { regions: ['local'] }))
      },
      [listResults(1)]: () => Response.json([]),
    })
    renderAt('/')
    await screen.findByText('API', undefined, { timeout: 4_000 })
    await goLive()
    await wait(6_000)
    const before = calls(fetchMock, QUORUM_URL)

    for (let i = 0; i < 40; i++) {
      send({ type: 'check.result', monitorId: 1 })
      await wait(250)
    }

    expect(calls(fetchMock, QUORUM_URL)).toBeGreaterThan(before + 1)
    expect(most).toBe(1)
  })

  it("doesn't keep saying up when every check stops", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let state: 'UP' | 'STALE' = 'UP'
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1, 'API')]),
      [QUORUM_URL]: () => Response.json(quorumPage([quorum(1, [state])], { regions: ['local'] })),
      [listResults(1)]: () => Response.json([]),
    })
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)
    const before = calls(fetchMock, QUORUM_URL)

    state = 'STALE'
    await wait(90_000)
    expect(row('API')).toHaveTextContent('1 of 1 up')
    expect(calls(fetchMock, QUORUM_URL)).toBe(before)

    await wait(6_000)
    expect(row('API')).toHaveTextContent('Not enough data0 of 1 regions reporting')
    expect(calls(fetchMock, QUORUM_URL)).toBe(before + 1)

    await wait(60_000)
    expect(calls(fetchMock, QUORUM_URL)).toBe(before + 1)
  })

  it("a late answer doesn't bring a removed monitor back", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const slow = gate()
    let shown = [monitor(1, 'API'), monitor(2, 'Shop')]
    let hold = false
    let held = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json(shown),
      [listResults(1)]: () => Response.json([]),
      [listResults(2)]: async () => {
        if (hold) {
          held += 1
          await slow.wait()
        }
        return Response.json(result('UP', 200))
      },
    })
    renderAt('/')
    await screen.findByText('Shop')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)

    hold = true
    send({ type: 'check.result', monitorId: 2 })
    await wait(MIN_RELOAD_GAP_MS)
    expect(held).toBe(1)
    shown = [monitor(1, 'API')]
    send({ type: 'monitor.changed', monitorId: 2, change: 'DELETED' })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(screen.queryByText('Shop')).not.toBeInTheDocument()

    slow.open()
    await wait(MIN_RELOAD_GAP_MS)
    expect(screen.queryByText('Shop')).not.toBeInTheDocument()
    expect(screen.getByText('API')).toBeInTheDocument()
  })

  it('other pages leave the quorum alone on check results', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/incidents?status=open&limit=100': () => Response.json([]),
      'GET /api/incidents?status=all&limit=100': () => Response.json([]),
    })
    renderAt('/incidents')
    await screen.findByRole('heading', { name: 'Incidents' })
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)
    const before = calls(fetchMock, QUORUM_URL)

    send({ type: 'check.result', monitorId: 1 })
    await wait(MIN_RELOAD_GAP_MS * 2)

    expect(calls(fetchMock, QUORUM_URL)).toBe(before)
  })

  it('reloads for events start at least a second apart', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))

    send({ type: 'monitor.changed', monitorId: 1, change: 'UPDATED' })
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(3))
    send({ type: 'monitor.changed', monitorId: 2, change: 'UPDATED' })
    await wait(MIN_RELOAD_GAP_MS / 2)
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(3)

    await wait(MIN_RELOAD_GAP_MS)
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(4)
  })

  it('an event during a load means exactly one more load after it', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const slow = gate()
    let listCalls = 0
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': async () => {
        listCalls += 1
        if (listCalls === 2) await slow.wait()
        return Response.json([monitor(1, 'API')])
      },
      [listResults(1)]: () => Response.json(result('UP', 100)),
    })
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(listCalls).toBe(2))

    for (let i = 0; i < 5; i++) send({ type: 'monitor.changed', monitorId: 1, change: 'UPDATED' })
    await wait(MIN_RELOAD_GAP_MS * 3)
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(2)

    slow.open()
    await wait(MIN_RELOAD_GAP_MS * 3)
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(3)
  })

  it("a slower full load doesn't put older results back", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const slow = gate()
    let resultCalls = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1, 'API')]),
      [listResults(1)]: async () => {
        resultCalls += 1
        if (resultCalls === 2) {
          await slow.wait()
          return Response.json(result('UP', 222))
        }
        return Response.json(result('UP', resultCalls === 1 ? 111 : 333))
      },
    })
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(resultCalls).toBe(2))

    send({ type: 'check.result', monitorId: 1 })
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(row('API')).toHaveTextContent('333 ms'))

    slow.open()
    await wait(MIN_RELOAD_GAP_MS)

    expect(row('API')).toHaveTextContent('333 ms')
  })

  it('while live it only polls every 5 minutes, and back to 30 s once the connection drops', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))

    await wait(REFRESH_MS * 2)
    expect(calls(fetchMock, 'GET /api/monitors')).toBe(2)

    act(() => FakeWebSocket.latest().serverClose(1006))
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(3))
    await wait(REFRESH_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(4))
  })

  it('still reloads on the 5 minute backstop while live', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = listApi()
    renderAt('/')
    await screen.findByText('API')
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(2))

    await wait(LIVE_BACKSTOP_MS)

    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors')).toBe(3))
  })
})

describe('monitor detail page, live', () => {
  function detailApi() {
    return mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(monitor(7, 'Shop')),
      [detailResults(7)]: () => Response.json(result('UP', 120)),
    })
  }

  it('reloads for its own monitor and ignores the others', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = detailApi()
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: 'Shop' })
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/monitors/7')).toBe(2))

    send({ type: 'check.result', monitorId: 8 })
    send({ type: 'incident.changed', incidentId: 1, monitorId: 8, change: 'OPENED' })
    send({ type: 'monitor.changed', monitorId: 8, change: 'DELETED' })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(calls(fetchMock, 'GET /api/monitors/7')).toBe(2)

    send({ type: 'check.result', monitorId: 7 })
    send({ type: 'incident.changed', incidentId: 2, monitorId: 7, change: 'RESOLVED' })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(calls(fetchMock, 'GET /api/monitors/7')).toBe(3)
  })

  it('reloads the verdict for its own check results', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let state: 'UP' | 'DOWN' = 'UP'
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(monitor(7, 'Shop')),
      [detailResults(7)]: () => Response.json([]),
      [QUORUM_URL]: () => Response.json(quorumPage([quorum(7, [state])], { regions: ['local'] })),
    })
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '1 of 1 up' })
    await goLive()
    await wait(MIN_RELOAD_GAP_MS * 2)
    const before = calls(fetchMock, QUORUM_URL)

    send({ type: 'check.result', monitorId: 8 })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(calls(fetchMock, QUORUM_URL)).toBe(before)

    state = 'DOWN'
    send({ type: 'check.result', monitorId: 7 })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(await screen.findByRole('heading', { name: '1 of 1 down' })).toBeInTheDocument()
    expect(calls(fetchMock, QUORUM_URL)).toBe(before + 1)
  })

  it('says the monitor is gone when it gets deleted', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = detailApi()
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: 'Shop' })
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)

    send({ type: 'monitor.changed', monitorId: 7, change: 'DELETED' })

    expect(await screen.findByRole('heading', { name: 'Monitor not found' })).toBeInTheDocument()
    const loads = calls(fetchMock, 'GET /api/monitors/7')
    await wait(REFRESH_MS * 2)
    expect(calls(fetchMock, 'GET /api/monitors/7')).toBe(loads)
  })
})

describe('incidents page, live', () => {
  it('reloads when an incident changes', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/incidents?status=open&limit=100': () => Response.json([]),
    })
    renderAt('/incidents')
    await screen.findByRole('heading', { name: 'Incidents' })
    await goLive()
    await wait(MIN_RELOAD_GAP_MS)
    await waitFor(() => expect(calls(fetchMock, 'GET /api/incidents?status=open&limit=100')).toBe(2))

    send({ type: 'check.result', monitorId: 1 })
    send({ type: 'monitor.changed', monitorId: 1, change: 'UPDATED' })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(calls(fetchMock, 'GET /api/incidents?status=open&limit=100')).toBe(2)

    send({ type: 'incident.changed', incidentId: 5, monitorId: 1, change: 'ACKNOWLEDGED' })
    await wait(MIN_RELOAD_GAP_MS * 2)
    expect(calls(fetchMock, 'GET /api/incidents?status=open&limit=100')).toBe(3)
  })
})
