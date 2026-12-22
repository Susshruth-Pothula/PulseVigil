import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import type { Monitor, RegionCheckResult } from '../api/monitors.ts'
import type { MonitorQuorum } from '../api/quorum.ts'
import type { UptimeRow } from '../api/uptime.ts'
import { MAX_PARALLEL_REQUESTS } from '../monitors/loadMonitors.ts'
import { gate, inMinutes, mockApi, noUptimeList, saveSession } from '../test/mockApi.ts'
import { QUORUM_URL, quorum, quorumPage, REGIONS } from '../test/quorum.ts'
import { REFRESH_MS } from './MonitorsPage.tsx'

const admin = { username: 'admin', roles: ['ADMIN'] }
const viewer = { username: 'viewer1', roles: ['VIEWER'] }

function monitor(id: number, overrides: Partial<Monitor> = {}): Monitor {
  return {
    id,
    name: `Monitor ${id}`,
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
    ...overrides,
  }
}

function results(statuses: ('UP' | 'DOWN')[], responseTimeMs = 120, region = 'local'): RegionCheckResult[] {
  const newest = Date.parse('2026-11-28T12:00:00Z')
  return statuses.map((status, i) => ({
    checkedAt: new Date(newest - i * 60_000).toISOString(),
    region,
    status,
    responseTimeMs,
    statusCode: status === 'UP' ? 200 : null,
    error: status === 'UP' ? null : 'Connection refused',
  }))
}

const resultsUrl = (id: number) => `GET /api/monitors/${id}/results?limit=34`
const uptimeUrl = 'GET /api/uptime?window=24h'

const threeRegionsUrl = (id: number) => `GET /api/monitors/${id}/results?limit=102`

function local(...monitors: MonitorQuorum[]) {
  return { [QUORUM_URL]: () => Response.json(quorumPage(monitors, { regions: ['local'] })) }
}

function threeRegions(...monitors: MonitorQuorum[]) {
  return { [QUORUM_URL]: () => Response.json(quorumPage(monitors)) }
}

function uptimeRow(monitorId: number, uptime: number | null, checks: number, upChecks: number): UptimeRow {
  return { monitorId, name: `Monitor ${monitorId}`, uptime, checks, upChecks }
}

function uptimeList(rows: UptimeRow[]) {
  return Response.json({ ...noUptimeList(), monitors: rows })
}

function renderLoggedIn() {
  saveSession('t', inMinutes(30))
  return render(
    <MemoryRouter initialEntries={['/']}>
      <App />
    </MemoryRouter>,
  )
}

function row(name: string): HTMLElement {
  return screen.getByText(name).closest('tr')!
}

function readout(label: string): string | null {
  return screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent ?? null
}

describe('monitor list', () => {
  it('shows each monitor with its verdict, details, lanes and 24h uptime', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () =>
        Response.json([
          monitor(1, { name: 'API' }),
          monitor(2, { name: 'Database', type: 'TCP', intervalSeconds: 300 }),
          monitor(3, { name: 'Old site', enabled: false }),
          monitor(4, { name: 'New site' }),
        ]),
      ...local(
        quorum(1, ['UP']),
        quorum(2, ['DOWN']),
        quorum(3, ['UP'], { situation: 'PAUSED' }),
        quorum(4, ['NO_DATA']),
      ),
      [resultsUrl(1)]: () => Response.json(results(['UP', 'UP', 'DOWN', 'UP'], 182)),
      [resultsUrl(2)]: () => Response.json(results(['DOWN'], 3)),
      [resultsUrl(3)]: () => Response.json(results(['UP'])),
      [resultsUrl(4)]: () => Response.json([]),
      [uptimeUrl]: () =>
        uptimeList([uptimeRow(1, 99.95, 2000, 1999), uptimeRow(2, 0, 10, 0), uptimeRow(3, 100, 5, 5), uptimeRow(4, null, 0, 0)]),
    })

    renderLoggedIn()

    expect(await screen.findByText('API')).toBeInTheDocument()

    expect(row('API')).toHaveTextContent('HTTP, every 1 min, https://m1.example.com')
    expect(row('API')).toHaveTextContent('1 of 1 up182 ms99.95%')
    expect(within(row('API')).getByRole('img')).toHaveAccessibleName(
      'Last 30 intervals: local failed in 1 of 4. Majority down in 1.',
    )
    expect(row('Database')).toHaveTextContent('TCP, every 5 min')
    expect(row('Database')).toHaveTextContent('1 of 1 downincident opens at the next check3 ms0%')
    expect(row('Old site')).toHaveTextContent('Paused120 ms100%')
    expect(row('New site')).toHaveTextContent('Not enough data0 of 1 regions reporting–No data')
  })

  it('draws a lane per region and the majority, oldest on the left, whatever order results arrive in', async () => {
    const [eu, us, ap] = REGIONS
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'API' })]),
      ...threeRegions(quorum(1, ['DOWN', 'DOWN', 'UP'])),
      [threeRegionsUrl(1)]: () =>
        Response.json(
          [
            ...results(['DOWN', 'DOWN', 'UP'], 1, eu),
            ...results(['DOWN', 'UP', 'UP'], 1, us),
            ...results(['UP', 'UP', 'UP'], 1, ap),
          ].reverse(),
        ),
    })

    renderLoggedIn()
    await screen.findByText('API')

    const lanes = [...row('API').querySelectorAll('.lane')].map((lane) =>
      [...lane.children].map((bar) => bar.className),
    )
    expect(lanes).toHaveLength(4)
    expect(lanes.every((lane) => lane.length === 30)).toBe(true)
    expect(lanes.map((lane) => lane.slice(26))).toEqual([
      ['none', 'up', 'down', 'down'],
      ['none', 'up', 'up', 'down'],
      ['none', 'up', 'up', 'up'],
      ['none', 'up', 'up', 'down'],
    ])
    const titles = [...row('API').querySelectorAll('.lane b')].map((bar) => bar.getAttribute('title'))
    expect(titles).toHaveLength(120)
    expect(titles[29]).toMatch(/^eu-central, .+: down, Connection refused$/)
    expect(titles[89]).toMatch(/^ap-south, .+: up in 1 ms$/)
    expect(titles[0]).toMatch(/^eu-central, .+ to .+: no result$/)
    expect(titles[119]).toMatch(/^Majority at .+: down, 1 up and 2 down of 3$/)
  })

  it('goes by the quorum, not by the newest single result', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'Split' }), monitor(2, { name: 'Broken' })]),
      ...threeRegions(quorum(1, ['UP', 'UP', 'DOWN']), quorum(2, ['DOWN', 'DOWN', 'UP'])),
      [threeRegionsUrl(1)]: () => Response.json(results(['DOWN'], 5, 'ap-south')),
      [threeRegionsUrl(2)]: () => Response.json(results(['UP'], 5, 'ap-south')),
    })

    renderLoggedIn()
    await screen.findByText('Split')

    expect(row('Split')).toHaveTextContent('1 of 3 failingap-south, below quorum')
    expect(row('Split').querySelector('.status-dot')).toHaveClass('up')
    expect(row('Broken')).toHaveTextContent('2 of 3 down')
    expect(row('Broken').querySelector('.status-dot')).toHaveClass('down')
    expect(readout('Up')).toBe('1')
    expect(readout('Down')).toBe('1')
    expect(screen.getByText(/2 of the 3 agree/)).toHaveTextContent('from eu-central, us-east and ap-south')
  })

  it("doesn't show the response time of a check older than the lanes", async () => {
    const [old] = results(['UP'], 2161)
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'API' })]),
      ...local(quorum(1, ['STALE'])),
      [resultsUrl(1)]: () => Response.json([{ ...old, checkedAt: '2026-11-23T12:00:00Z' }]),
    })

    renderLoggedIn()
    await screen.findByText('API')

    expect(row('API')).toHaveTextContent('Not enough data')
    expect(row('API')).not.toHaveTextContent('2161 ms')
  })

  it('counts from the quorum even when results for a monitor failed', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () =>
        Response.json([monitor(1, { name: 'A' }), monitor(2, { name: 'B' }), monitor(3, { name: 'C', enabled: false })]),
      ...local(quorum(1, ['UP']), quorum(2, ['NO_DATA']), quorum(3, ['UP'], { situation: 'PAUSED' })),
      [resultsUrl(1)]: () => Response.json({ detail: 'Something broke' }, { status: 500 }),
      [resultsUrl(2)]: () => Response.json([]),
      [resultsUrl(3)]: () => Response.json([]),
    })

    renderLoggedIn()
    await screen.findByText('A')

    expect(row('A')).toHaveTextContent("Results couldn't be loaded1 of 1 up")
    expect(['Down', 'Up', 'Paused', 'Pending'].map(readout)).toEqual(['0', '1', '1', '1'])
  })

  it('loads every page of the quorum', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'First' }), monitor(101, { name: 'Last' })]),
      [QUORUM_URL]: () => Response.json(quorumPage([quorum(1, ['UP'])], { regions: ['local'], nextAfter: 100 })),
      'GET /api/quorum?after=100&limit=100': () =>
        Response.json(quorumPage([quorum(101, ['DOWN'])], { regions: ['local'] })),
      [resultsUrl(1)]: () => Response.json([]),
      [resultsUrl(101)]: () => Response.json([]),
    })

    renderLoggedIn()
    await screen.findByText('Last')

    expect(row('Last')).toHaveTextContent('1 of 1 down')
    expect(readout('Down')).toBe('1')
    expect(screen.getByRole('link', { name: 'Monitors 2' })).toBeInTheDocument()
  })

  it("doesn't pass off the first page as everything when the second one fails", async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'First' })]),
      [QUORUM_URL]: () => Response.json(quorumPage([quorum(1, ['UP'])], { regions: ['local'], nextAfter: 100 })),
      'GET /api/quorum?after=100&limit=100': () => Response.json({ detail: 'boom' }, { status: 500 }),
      [resultsUrl(1)]: () => Response.json([]),
    })

    renderLoggedIn()
    await screen.findByText('First')

    expect(readout('Up')).toBe('–')
    expect(row('First')).toHaveTextContent('Unknown')
    expect(screen.getByText(/Couldn't load the live quorum/)).toHaveTextContent('boom')
    expect(screen.getByRole('link', { name: 'Monitors' })).toBeInTheDocument()
  })

  it('shows no target and no Edit to a guest', async () => {
    mockApi({
      'GET /api/public/settings': () => Response.json({ publicRead: true, contact: { email: null, linkedin: null } }),
      'GET /api/monitors': () => Response.json([{ ...monitor(1, { name: 'API' }), target: null }]),
      ...local(quorum(1, ['UP'])),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
    })

    render(
      <MemoryRouter initialEntries={['/']}>
        <App />
      </MemoryRouter>,
    )
    await screen.findByText('API')

    expect(row('API').querySelector('.monitor-meta')?.textContent).toBe('HTTP, every 1 min')
    expect(row('API')).not.toHaveTextContent('null')
    expect(screen.queryByRole('link', { name: 'Edit API' })).not.toBeInTheDocument()
    expect(screen.queryByText('Actions')).not.toBeInTheDocument()
  })

  it('keeps the same heading while loading and after loading', async () => {
    const listGate = gate()
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': async () => {
        await listGate.wait()
        return Response.json([])
      },
    })

    renderLoggedIn()
    await screen.findByText('Loading monitors...')
    const headingWhileLoading = screen.getByRole('heading', { name: 'Monitors' })

    await act(async () => {
      listGate.open()
    })
    await screen.findByText('No monitors yet')

    expect(headingWhileLoading).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Monitors' })).toBe(headingWhileLoading)
  })

  it('shows an empty state that depends on the role', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([]),
    })

    renderLoggedIn()

    expect(await screen.findByText('No monitors yet')).toBeInTheDocument()
    expect(screen.getByText('An admin can add monitors.')).toBeInTheDocument()
  })

  it('shows an error with a way to try again', async () => {
    let calls = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => {
        calls++
        return calls === 1
          ? Response.json({ detail: 'Database is down' }, { status: 503 })
          : Response.json([monitor(1, { name: 'API' })])
      },
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
    })

    renderLoggedIn()

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't load monitors. Database is down")
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByText('API')).toBeInTheDocument()
  })

  it(`sends at most ${MAX_PARALLEL_REQUESTS} results requests at once`, async () => {
    const ids = Array.from({ length: 10 }, (_, i) => i + 1)
    let running = 0
    let mostAtOnce = 0
    const routes: Record<string, () => Promise<Response>> = {}
    for (const id of ids) {
      routes[resultsUrl(id)] = async () => {
        running++
        mostAtOnce = Math.max(mostAtOnce, running)
        await new Promise((resolve) => setTimeout(resolve, 10))
        running--
        return Response.json(results(['UP']))
      }
    }
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json(ids.map((id) => monitor(id))),
      ...routes,
    })

    renderLoggedIn()

    expect(await screen.findByText('Monitor 10')).toBeInTheDocument()
    expect(mostAtOnce).toBe(MAX_PARALLEL_REQUESTS)
  })
})

describe('open incidents', () => {
  const incident = { id: 31, startedAt: '2026-12-01T10:00:00Z', resolvedAt: null, open: true }

  it('counts them in the readout and the sidebar', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1), monitor(2)]),
      ...local(
        quorum(1, ['DOWN'], { situation: 'INCIDENT_OPEN', incident }),
        quorum(2, ['DOWN'], { situation: 'INCIDENT_OPEN', incident: { ...incident, id: 32 } }),
      ),
      [resultsUrl(1)]: () => Response.json([]),
      [resultsUrl(2)]: () => Response.json([]),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')

    expect(row('Monitor 1')).toHaveTextContent('incident #31 open since')
    const link = within(screen.getByText('Open incidents').parentElement!).getByRole('link')
    expect(link).toHaveTextContent(/^2oldest since/)
    expect(link).toHaveAttribute('href', '/incidents')
    expect(screen.getByRole('link', { name: 'Incidents 2 open' })).toBeInTheDocument()
  })

  it("doesn't claim one before it exists", async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      ...local(quorum(1, ['DOWN'])),
      [resultsUrl(1)]: () => Response.json([]),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')

    expect(row('Monitor 1')).toHaveTextContent('incident opens at the next check')
    expect(document.body).not.toHaveTextContent('open since')
    expect(readout('Open incidents')).toBe('0')
    expect(screen.getByRole('link', { name: 'Incidents' })).toBeInTheDocument()
  })
})

describe('when the quorum fails', () => {
  it('still shows the monitors, without making up verdicts', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      [QUORUM_URL]: () => Response.json({ detail: 'boom' }, { status: 500 }),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')

    expect(screen.getByText(/Couldn't load the live quorum/)).toBeInTheDocument()
    expect(row('Monitor 1')).toHaveTextContent('Unknown120 ms')
    expect(readout('Up')).toBe('–')
  })

  it('keeps the last verdicts and says so', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let calls = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      [QUORUM_URL]: () => {
        calls++
        return calls === 1
          ? Response.json(quorumPage([quorum(1, ['UP'])], { regions: ['local'] }))
          : Response.json({ detail: 'boom' }, { status: 500 })
      },
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    expect(await screen.findByText(/Couldn't refresh the live quorum/)).toBeInTheDocument()
    expect(row('Monitor 1')).toHaveTextContent('1 of 1 up')
  })
})

describe('uptime', () => {
  const summaryUptime = () => readout('Uptime 24h, all monitors')

  it('shows all monitors together in the summary, counting every check once', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1), monitor(2)]),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [resultsUrl(2)]: () => Response.json(results(['DOWN'])),
      [uptimeUrl]: () => uptimeList([uptimeRow(1, 100, 1, 1), uptimeRow(2, 50, 1000, 500)]),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')

    await waitFor(() => expect(summaryUptime()).toBe('50.049%'))
  })

  it('says No data, not 100%, when there were no checks', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      [resultsUrl(1)]: () => Response.json([]),
      [uptimeUrl]: () => uptimeList([uptimeRow(1, null, 0, 0)]),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')

    await waitFor(() => expect(summaryUptime()).toBe('No data'))
    expect(row('Monitor 1')).toHaveTextContent('–No data')
  })

  it("still shows the monitors when uptime can't be loaded", async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      ...local(quorum(1, ['UP'])),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [uptimeUrl]: () => Response.json({ detail: 'boom' }, { status: 500 }),
    })

    renderLoggedIn()

    expect(await screen.findByText('Monitor 1')).toBeInTheDocument()
    expect(row('Monitor 1')).toHaveTextContent('1 of 1 up')
    expect(row('Monitor 1')).toHaveTextContent('120 ms–')
    expect(summaryUptime()).toBe('–')
    expect(readout('Up')).toBe('1')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('keeps the monitors and their counts when a later uptime refresh fails', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let uptimeCalls = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'API' })]),
      ...local(quorum(1, ['UP'])),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [uptimeUrl]: () => {
        uptimeCalls++
        return uptimeCalls === 1 ? uptimeList([uptimeRow(1, 99.95, 2000, 1999)]) : Response.json({}, { status: 500 })
      },
    })

    renderLoggedIn()
    await waitFor(() => expect(row('API')).toHaveTextContent('99.95%'))

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    await waitFor(() => expect(row('API')).toHaveTextContent('120 ms–'))
    expect(uptimeCalls).toBe(2)
    expect(row('API')).toHaveTextContent('1 of 1 up')
    expect(readout('Up')).toBe('1')
    expect(summaryUptime()).toBe('–')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByText(/Couldn't refresh/)).not.toBeInTheDocument()
  })

  it('shows –, never NaN%, when the uptime counts are malformed', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [uptimeUrl]: () => uptimeList([{ monitorId: 1, name: 'Monitor 1', uptime: 'lots', checks: 10 } as unknown as UptimeRow]),
    })

    renderLoggedIn()
    await screen.findByText('Monitor 1')

    await waitFor(() => expect(summaryUptime()).toBe('–'))
    expect(row('Monitor 1')).toHaveTextContent('120 ms–')
    expect(document.body).not.toHaveTextContent('NaN')
  })

  it('takes the maintenance badge away when the next refresh says maintenance is over', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let listCalls = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => {
        listCalls++
        return Response.json([monitor(1, { name: 'API', inMaintenance: listCalls === 1 })])
      },
      [resultsUrl(1)]: () => Response.json(results(['DOWN'])),
    })

    renderLoggedIn()
    await screen.findByText('API')
    expect(within(row('API')).getByText('Maintenance')).toBeInTheDocument()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    await waitFor(() => expect(within(row('API')).queryByText('Maintenance')).not.toBeInTheDocument())
    expect(listCalls).toBe(2)
  })

  it('marks monitors that are under maintenance', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () =>
        Response.json([monitor(1, { name: 'API', inMaintenance: true }), monitor(2, { name: 'Shop' })]),
      [resultsUrl(1)]: () => Response.json(results(['DOWN'])),
      [resultsUrl(2)]: () => Response.json(results(['UP'])),
    })

    renderLoggedIn()
    await screen.findByText('API')

    expect(within(row('API')).getByText('Maintenance')).toBeInTheDocument()
    expect(within(row('Shop')).queryByText('Maintenance')).not.toBeInTheDocument()
  })
})

describe('refreshing', () => {
  it('reloads the list on a timer', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let calls = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => {
        calls++
        return Response.json(calls === 1 ? [monitor(1, { name: 'API' })] : [monitor(1, { name: 'API' }), monitor(2, { name: 'Shop' })])
      },
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [resultsUrl(2)]: () => Response.json(results(['UP'])),
    })

    renderLoggedIn()
    await screen.findByText('API')
    expect(screen.queryByText('Shop')).not.toBeInTheDocument()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    expect(await screen.findByText('Shop')).toBeInTheDocument()
  })

  it("doesn't start a new refresh while the last one is still running", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let listCalls = 0
    const slowResults = gate()
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => {
        listCalls++
        return Response.json([monitor(1, { name: 'API' })])
      },
      [resultsUrl(1)]: async () => {
        if (listCalls === 1) return Response.json(results(['UP']))
        await slowResults.wait()
        return Response.json(results(['DOWN'], 777))
      },
    })

    renderLoggedIn()
    await screen.findByText('API')
    expect(listCalls).toBe(1)

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(listCalls).toBe(2)

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS * 2 + 1000)
    })
    expect(listCalls).toBe(2)

    await act(async () => {
      slowResults.open()
    })
    await waitFor(() => expect(row('API')).toHaveTextContent('777 ms'))
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(listCalls).toBe(3)
  })
})
