import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import type { Incident, IncidentDetail } from '../api/incidents.ts'
import type { Monitor, RegionCheckResult } from '../api/monitors.ts'
import type { MonitorQuorum } from '../api/quorum.ts'
import type { MonitorUptime, Slo } from '../api/uptime.ts'
import { formatMoment, formatTime } from '../incidents/format.ts'
import { gate, inMinutes, mockApi, noUptime, saveSession } from '../test/mockApi.ts'
import { EVALUATED_AT, QUORUM_URL, quorum, quorumPage, REGIONS } from '../test/quorum.ts'
import { REFRESH_MS } from './MonitorsPage.tsx'

const admin = { username: 'admin', roles: ['ADMIN'] }
const viewer = { username: 'viewer1', roles: ['VIEWER'] }

const shop: Monitor = {
  id: 7,
  name: 'Shop',
  type: 'HTTP',
  target: 'https://shop.example.com',
  intervalSeconds: 60,
  timeoutMs: 5000,
  expectedStatus: null,
  enabled: true,
  createdAt: '2026-11-28T10:00:00Z',
  updatedAt: '2026-11-28T10:00:00Z',
  onStatusPage: false,
  inMaintenance: false,
}

const resultsUrl = 'GET /api/monitors/7/results?limit=200'

function results(list: [('UP' | 'DOWN'), number, string?][], region = 'local'): RegionCheckResult[] {
  const newest = Date.parse('2026-11-29T12:00:00Z')
  return list.map(([status, ms, error], i) => ({
    checkedAt: new Date(newest - i * 60_000).toISOString(),
    region,
    status,
    responseTimeMs: ms,
    statusCode: status === 'UP' ? 200 : null,
    error: error ?? null,
  }))
}

function renderAt(path: string) {
  saveSession('t', inMinutes(30))
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

function stat(label: string): string | null {
  return screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent ?? null
}

function calls(fetchMock: ReturnType<typeof mockApi>, key: string) {
  return fetchMock.mock.calls.filter(([url, init]) => `${init?.method ?? 'GET'} ${url}` === key)
}

describe('monitor detail page', () => {
  it('shows the monitor, its figures and chart', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['DOWN', 5000, 'Timed out after 5000 ms'], ['UP', 300], ['UP', 100]])),
    })

    renderAt('/monitors/7')

    expect(await screen.findByRole('heading', { name: 'Shop' })).toBeInTheDocument()
    expect(document.querySelector('.detail-meta')?.textContent).toBe(
      'HTTP check of https://shop.example.com every 1 min, times out after 5000 ms',
    )
    expect(stat('Average response')).toBe('200 ms')
    expect(screen.queryByText('Success rate')).not.toBeInTheDocument()
    expect(screen.getByRole('group', { name: /Response time chart for the last 3 checks/ })).toBeInTheDocument()
  })

  it('opens from the monitor name in the list', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([shop]),
      'GET /api/monitors/7/results?limit=34': () => Response.json([]),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json([]),
    })
    renderAt('/')

    fireEvent.click(await screen.findByRole('link', { name: 'Shop' }))

    expect(await screen.findByRole('heading', { name: 'Shop' })).toBeInTheDocument()
    expect(await screen.findByText('No checks yet. The chart fills in as checks come in.')).toBeInTheDocument()
  })

  it('says so when the monitor does not exist', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/99': () => Response.json({ detail: 'Monitor 99 not found' }, { status: 404 }),
      'GET /api/monitors/99/results?limit=200': () => Response.json({ detail: 'Monitor 99 not found' }, { status: 404 }),
    })

    renderAt('/monitors/99')

    expect(await screen.findByRole('heading', { name: 'Monitor not found' })).toBeInTheDocument()
  })

  it('hides the admin actions from viewers', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: 'Shop' })

    for (const name of ['Edit', 'Pause', 'Delete']) {
      expect(screen.queryByRole('button', { name })).not.toBeInTheDocument()
      expect(screen.queryByRole('link', { name })).not.toBeInTheDocument()
    }
  })
})

describe('quorum panel', () => {
  const [eu, us, ap] = REGIONS
  const minute = (ago: number) => new Date(Date.parse(EVALUATED_AT) - ago * 60_000 - 30_000).toISOString()
  const openIncident = { id: 31, startedAt: minute(1), resolvedAt: null, open: true }

  function checks(region: string, statuses: ('UP' | 'DOWN')[]): RegionCheckResult[] {
    return statuses.map((status, i) => ({
      region,
      status,
      checkedAt: minute(i),
      responseTimeMs: 40 + i,
      statusCode: status === 'UP' ? 200 : 503,
      error: status === 'UP' ? null : 'Expected HTTP 200, got 503',
    }))
  }

  function listed(overrides: Partial<Incident> = {}): Incident {
    return {
      id: 31,
      monitorId: 7,
      monitorName: 'Shop',
      open: true,
      startedAt: minute(1),
      resolvedAt: null,
      downRegions: 2,
      requiredRegions: 2,
      cause: 'Expected HTTP 200, got 503',
      reopenCount: 0,
      lastReopenedAt: null,
      acknowledgedAt: null,
      acknowledgedBy: null,
      ...overrides,
    }
  }

  function routes(
    state: MonitorQuorum | (() => Response),
    all: RegionCheckResult[],
    more: Record<string, (init?: RequestInit) => Response | Promise<Response>> = {},
  ) {
    return mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(all),
      [QUORUM_URL]: typeof state === 'function' ? state : () => Response.json(quorumPage([state])),
      ...more,
    })
  }

  const down = quorum(7, ['DOWN', 'DOWN', 'UP'], { situation: 'INCIDENT_OPEN', incident: openIncident })
  for (const vote of down.votes) if (vote.state === 'DOWN') vote.error = 'Expected HTTP 200, got 503'
  for (const vote of down.votes) if (vote.state === 'UP') vote.statusCode = 200
  const split = [...checks(eu, ['DOWN', 'DOWN', 'UP']), ...checks(us, ['DOWN', 'UP']), ...checks(ap, ['UP', 'UP'])]

  function regionRow(region: string): HTMLElement {
    return screen.getByRole('rowheader', { name: region }).closest('tr')!
  }

  function verdict(): HTMLElement {
    return document.getElementById('verdict')!
  }

  function markers(): [string, string][] {
    return [...document.querySelectorAll<HTMLElement>('.marker')].map((marker) => [marker.title, marker.style.left])
  }

  it('explains the verdict and shows what every region says', async () => {
    routes(down, split, { 'GET /api/monitors/7/incidents?limit=10': () => Response.json([listed()]) })
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 down' })

    expect(screen.getByText(/That's 2 of 3 and it takes 2/)).toHaveTextContent(
      `eu-central has failed since ${formatMoment(minute(1))}`,
    )
    expect(screen.getByRole('img', { name: '2 of 3 regions report it down, 2 needed to count as down' })).toBeInTheDocument()
    expect(regionRow(eu)).toHaveTextContent(`Failing since ${formatMoment(minute(1))}, 2 checks`)
    expect(regionRow(us)).toHaveTextContent('Expected HTTP 200, got 503')
    expect(regionRow(ap)).toHaveTextContent(`Up since at least ${formatMoment(minute(1))}, 2 checks loaded`)
    expect(regionRow(ap)).toHaveTextContent('HTTP 200')
    expect(screen.getAllByRole('img', { name: /intervals/ })).toHaveLength(4)
    expect(document.querySelectorAll('.lane b')).toHaveLength(160)
  })

  it('goes by the quorum and says the same as the dashboard, not what the newest check says', async () => {
    routes(quorum(7, ['UP', 'UP', 'DOWN']), [...checks(ap, ['DOWN'])], {
      'GET /api/monitors': () => Response.json([shop]),
      'GET /api/monitors/7/results?limit=34': () => Response.json([]),
      'GET /api/monitors/7/results?limit=102': () => Response.json(checks(ap, ['DOWN'])),
    })
    renderAt('/')
    const link = await screen.findByRole('link', { name: 'Shop' })
    const dashboard = link.closest('tr')!.querySelector('.verdict-cell')!.firstChild!.textContent

    fireEvent.click(link)
    expect(await screen.findByRole('heading', { name: dashboard! })).toBe(verdict())
    expect(dashboard).toBe('1 of 3 failing')
    expect(verdict()).toHaveClass('up')
  })

  it("doesn't claim one long failure across a recovery", async () => {
    const all = [...checks(eu, ['DOWN', 'UP', 'DOWN', 'DOWN', 'DOWN']), ...checks(us, ['UP', 'UP']), ...checks(ap, ['UP', 'UP'])]
    routes(quorum(7, ['DOWN', 'UP', 'UP']), all)
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '1 of 3 failing' })

    expect(screen.getByText(/still counts as up/)).toHaveTextContent(`eu-central has failed since ${formatMoment(minute(0))}.`)
    expect(regionRow(eu)).toHaveTextContent(`Failing since ${formatMoment(minute(0))}, 1 check`)
    expect(document.body).not.toHaveTextContent(`since ${formatMoment(minute(4))}`)
  })

  it('never makes a stale result look healthy', async () => {
    const stale = quorum(7, ['UP', 'UP', 'STALE'])
    stale.votes[2] = { ...stale.votes[2], status: 'UP', responseTimeMs: 90, statusCode: 200, checkedAt: minute(5) }
    routes(stale, [...checks(eu, ['UP']), ...checks(us, ['UP'])])
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 up' })

    expect(regionRow(ap)).toHaveTextContent('Not reportingWas up: HTTP 200')
    expect(regionRow(ap).querySelector('.region-now')).toHaveClass('old')
    expect(regionRow(ap).querySelector('.up')).toBeNull()
    expect(document.querySelectorAll('.meter-squares .silent')).toHaveLength(1)
  })

  it('has no verdict when the quorum never loaded, but still shows the results', async () => {
    routes(() => Response.json({ detail: 'boom' }, { status: 500 }), split)
    renderAt('/monitors/7')

    expect(await screen.findByRole('heading', { name: 'Verdict unavailable' })).toBeInTheDocument()
    expect(regionRow(eu)).toHaveTextContent('Not known right nowWas failing: Expected HTTP 200, got 503')
    expect(regionRow(ap)).toHaveTextContent('Not known right nowWas up: HTTP 200')
    expect(document.querySelector('.region-now.up, .region-now.down, .verdict.up, .verdict.down')).toBeNull()
    expect(screen.getByRole('group', { name: /Response time chart/ })).toBeInTheDocument()
  })

  it("doesn't present an old verdict as current when the quorum stops loading", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let fails = false
    routes(
      () => (fails ? Response.json({ detail: 'boom' }, { status: 500 }) : Response.json(quorumPage([down]))),
      split,
    )
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 down' })

    fails = true
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    expect(await screen.findByRole('heading', { name: 'Last known: 2 of 3 down' })).toHaveClass('unknown')
    expect(screen.getByText(`As of ${formatMoment(EVALUATED_AT)}`)).toBeInTheDocument()
    expect(screen.getByText(/Couldn't refresh the live quorum/)).toHaveTextContent('boom')
    expect(regionRow(eu)).toHaveTextContent('Not known right now')
    expect(document.querySelector('.region-now.up, .region-now.down, .meter-squares .down')).toBeNull()

    fails = false
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(await screen.findByRole('heading', { name: '2 of 3 down' })).toHaveClass('down')
  })

  it('marks when an incident opened, at the saved time', async () => {
    const startedAt = new Date(Date.parse(EVALUATED_AT) - 10 * 60_000).toISOString()
    routes(down, split, { 'GET /api/monitors/7/incidents?limit=10': () => Response.json([listed({ startedAt })]) })
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 down' })

    expect(markers()).toEqual([[`Incident #31 opened ${formatMoment(startedAt)}`, '75%']])
  })

  it("doesn't draw an incident that opened before the visible intervals", async () => {
    const startedAt = new Date(Date.parse(EVALUATED_AT) - 41 * 60_000).toISOString()
    const earlier = { ...down, incident: { ...openIncident, startedAt } }
    routes(earlier, split, { 'GET /api/monitors/7/incidents?limit=10': () => Response.json([listed({ startedAt })]) })
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 down' })

    expect(markers()).toEqual([])
    expect(screen.queryByText(/upright lines/)).not.toBeInTheDocument()
    expect(screen.getByText(/That's 2 of 3/)).toHaveTextContent(`Incident #31 opened at ${formatMoment(startedAt)}.`)
  })

  it('loads the history of a reopened incident once and marks every step', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const incident = listed({ startedAt: minute(30), reopenCount: 1, lastReopenedAt: minute(10) })
    const history: IncidentDetail = {
      incident,
      events: [
        { id: 1, kind: 'OPENED', at: minute(30) },
        { id: 2, kind: 'RESOLVED', at: minute(20) },
        { id: 3, kind: 'REOPENED', at: minute(10) },
      ],
      eventsOmitted: 0,
      unrecordedReopens: 0,
    }
    const fetchMock = routes(down, split, {
      'GET /api/monitors/7/incidents?limit=10': () => Response.json([incident]),
      'GET /api/incidents/31': () => Response.json(history),
    })
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 down' })

    expect([...document.querySelectorAll('.marker')].map((marker) => marker.className)).toEqual([
      'marker opened',
      'marker resolved',
      'marker reopened',
    ])
    expect(screen.queryByText(/earlier incident times/)).not.toBeInTheDocument()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(calls(fetchMock, resultsUrl)).toHaveLength(2)
    expect(calls(fetchMock, 'GET /api/incidents/31')).toHaveLength(1)
  })

  it('says when some incident times are missing', async () => {
    const incident = listed({ startedAt: minute(30), reopenCount: 1, lastReopenedAt: minute(10) })
    routes(down, split, {
      'GET /api/monitors/7/incidents?limit=10': () => Response.json([incident]),
      'GET /api/incidents/31': () => Response.json({ detail: 'boom' }, { status: 500 }),
    })
    renderAt('/monitors/7')
    await screen.findByRole('heading', { name: '2 of 3 down' })

    expect(markers()).toHaveLength(2)
    expect(screen.getByText("Some earlier incident times are missing, so they aren't marked.")).toBeInTheDocument()
  })

  describe('when only part of the visible history is loaded', () => {
    const oneRegion = (count: number, newestSecondsAgo: number) =>
      Array.from({ length: count }, (_, i): RegionCheckResult => ({
        region: eu,
        status: 'UP',
        checkedAt: new Date(Date.parse(EVALUATED_AT) - (newestSecondsAgo + i * 5) * 1000).toISOString(),
        responseTimeMs: 40,
        statusCode: 200,
        error: null,
      }))

    async function euBars(results: RegionCheckResult[]) {
      routes(quorum(7, ['UP', 'UP', 'UP']), results)
      renderAt('/monitors/7')
      await screen.findByRole('heading', { name: '3 of 3 up' })
      return [...screen.getByRole('img', { name: /^eu-central: / }).children] as HTMLElement[]
    }

    it('says so, even when some results are newer than the quorum', async () => {
      const bars = await euBars(oneRegion(200, -60))
      expect(bars[0].title).toMatch(/older results not loaded$/)
      const oldestWithChecks = bars.find((bar) => bar.title.includes('checks failed'))!
      expect(oldestWithChecks).toHaveClass('none')
      expect(bars.at(-1)).toHaveClass('up')
    })

    it("doesn't say so when everything there is was loaded", async () => {
      const bars = await euBars(oneRegion(199, 60))
      expect(bars[0].title).toMatch(/no result$/)
      expect(document.querySelector('[title*="not loaded"]')).toBeNull()
    })
  })

  it('shows a guest no target and no buttons', async () => {
    mockApi({
      'GET /api/public/settings': () => Response.json({ publicRead: true, contact: { email: null, linkedin: null } }),
      'GET /api/monitors/7': () => Response.json({ ...shop, target: null }),
      [resultsUrl]: () => Response.json(split),
      [QUORUM_URL]: () => Response.json(quorumPage([down])),
    })
    render(
      <MemoryRouter initialEntries={['/monitors/7']}>
        <App />
      </MemoryRouter>,
    )
    await screen.findByRole('heading', { name: '2 of 3 down' })

    expect(document.querySelector('.detail-meta')?.textContent).toBe('HTTP check every 1 min, times out after 5000 ms')
    expect(document.body).not.toHaveTextContent('null')
    for (const name of ['Edit', 'Pause', 'Delete']) {
      expect(screen.queryByRole(name === 'Edit' ? 'link' : 'button', { name })).not.toBeInTheDocument()
    }
  })
})

describe('uptime and SLO', () => {
  const uptimeUrl = 'GET /api/monitors/7/uptime'
  const exactFrom = '2026-11-22T12:00:00Z'

  function uptime(slo: Partial<Slo> = {}): MonitorUptime {
    const base = noUptime(7)
    const values: Record<string, number | null> = { '24h': 99.95, '7d': 100, '30d': 99.95, '90d': null }
    return {
      ...base,
      windows: base.windows.map((window) => ({
        ...window,
        uptime: values[window.window],
        maintenanceExclusion: window.window === '30d' || window.window === '90d' ? 'HOURLY_BEFORE_EXACT_FROM' : 'EXACT',
        exactFrom: window.window === '30d' || window.window === '90d' ? exactFrom : window.from,
      })),
      regions24h: [
        { region: 'eu-central', uptime: 100, checks: 1000, upChecks: 1000 },
        { region: 'us-east', uptime: 99.9, checks: 1000, upChecks: 999 },
      ],
      slo: {
        ...base.slo,
        uptime: 99.95,
        met: true,
        errorBudgetRemaining: 0.5,
        usedDowntimeMinutes: 21.6,
        ...slo,
      },
    }
  }

  function routes(answer: () => Response) {
    return {
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['UP', 100]])),
      [uptimeUrl]: answer,
    }
  }

  function slo(): HTMLElement {
    return screen.getByRole('group', { name: /SLO/ })
  }

  function budgetFill(): HTMLElement | null {
    return slo().querySelector('.budget-fill')
  }

  it('shows uptime for every window', async () => {
    mockApi(routes(() => Response.json(uptime())))

    renderAt('/monitors/7')

    expect(await screen.findByText('Uptime 24h', { selector: 'dt' })).toBeInTheDocument()
    expect(stat('Uptime 24h')).toBe('99.95%')
    expect(stat('Uptime 7d')).toBe('100%')
    expect(stat('Uptime 30d')).toBe('99.95%')
    expect(stat('Uptime 90d')).toBe('No data')
  })

  it('says maintenance is left out in whole hours only for the windows where it is, from exactFrom', async () => {
    mockApi(routes(() => Response.json(uptime())))

    renderAt('/monitors/7')

    const note = await screen.findByText(/maintenance is left out in whole hours/)
    expect(note).toHaveTextContent(`30d and 90d: before ${formatTime(exactFrom)},`)
    expect(note).not.toHaveTextContent('24h')
    expect(note).not.toHaveTextContent('7d')
  })

  it('has no whole-hours note when every window is exact', async () => {
    mockApi(routes(() => Response.json(noUptime(7))))

    renderAt('/monitors/7')

    expect(await screen.findByText('Uptime 24h', { selector: 'dt' })).toBeInTheDocument()
    expect(screen.queryByText(/whole hours/)).not.toBeInTheDocument()
  })

  it('shows a met SLO with the error budget left', async () => {
    mockApi(routes(() => Response.json(uptime())))

    renderAt('/monitors/7')

    await screen.findByText('Uptime 24h', { selector: 'dt' })
    expect(slo()).toHaveTextContent('SLO: 99.9% over 30d')
    expect(within(slo()).getByText('Met')).toBeInTheDocument()
    expect(slo()).toHaveTextContent('Error budget left 50%')
    expect(budgetFill()).toHaveStyle({ width: '50%' })
    expect(slo()).toHaveTextContent('About 21.6 of 43.2 min downtime budget used (an estimate')
  })

  it('shows an overspent budget as negative, with an empty bar that says why', async () => {
    mockApi(routes(() => Response.json(uptime({ uptime: 99.8, met: false, errorBudgetRemaining: -1, usedDowntimeMinutes: 86.4 }))))

    renderAt('/monitors/7')

    await screen.findByText('Uptime 24h', { selector: 'dt' })
    expect(within(slo()).getByText('Not met')).toBeInTheDocument()
    expect(slo()).toHaveTextContent('Error budget left -100% (overspent)')
    expect(budgetFill()).toHaveStyle({ width: '0%' })
    expect(budgetFill()).toHaveClass('overspent')
  })

  it('shows No data yet without saying the SLO was met or missed', async () => {
    mockApi(routes(() => Response.json(noUptime(7))))

    renderAt('/monitors/7')

    await screen.findByText('Uptime 24h', { selector: 'dt' })
    expect(within(slo()).getByText('No data yet')).toBeInTheDocument()
    expect(within(slo()).queryByText('Met')).not.toBeInTheDocument()
    expect(within(slo()).queryByText('Not met')).not.toBeInTheDocument()
    expect(budgetFill()).toBeNull()
    expect(slo()).not.toHaveTextContent('budget')
  })

  it("still shows the monitor when its uptime can't be loaded", async () => {
    mockApi(routes(() => Response.json({ detail: 'boom' }, { status: 500 })))

    renderAt('/monitors/7')

    expect(await screen.findByRole('heading', { name: 'Shop' })).toBeInTheDocument()
    expect(screen.getByText("Couldn't load uptime.")).toBeInTheDocument()
    expect(stat('Average response')).toBe('100 ms')
    expect(screen.getByRole('group', { name: /Response time chart/ })).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('marks a monitor that is under maintenance', async () => {
    mockApi({
      ...routes(() => Response.json(noUptime(7))),
      'GET /api/monitors/7': () => Response.json({ ...shop, inMaintenance: true }),
    })

    renderAt('/monitors/7')

    expect(await screen.findByText('Maintenance')).toBeInTheDocument()
  })

  it('keeps the last uptime and SLO, and says so, when a refresh of them fails', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let uptimeCalls = 0
    mockApi(
      routes(() => {
        uptimeCalls++
        return uptimeCalls === 1 ? Response.json(uptime()) : Response.json({ detail: 'boom' }, { status: 500 })
      }),
    )

    renderAt('/monitors/7')
    await waitFor(() => expect(stat('Uptime 24h')).toBe('99.95%'))

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    expect(await screen.findByText("Couldn't refresh uptime. Showing the last loaded numbers.")).toBeInTheDocument()
    expect(uptimeCalls).toBe(2)
    expect(stat('Uptime 24h')).toBe('99.95%')
    expect(within(slo()).getByText('Met')).toBeInTheDocument()
    expect(stat('Average response')).toBe('100 ms')
    expect(screen.queryByText("Couldn't load uptime.")).not.toBeInTheDocument()
  })

  it('takes the maintenance badge away when the next refresh says maintenance is over', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let monitorCalls = 0
    mockApi({
      ...routes(() => Response.json(noUptime(7))),
      'GET /api/monitors/7': () => {
        monitorCalls++
        return Response.json({ ...shop, inMaintenance: monitorCalls === 1 })
      },
    })

    renderAt('/monitors/7')
    expect(await screen.findByText('Maintenance')).toBeInTheDocument()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })

    await waitFor(() => expect(screen.queryByText('Maintenance')).not.toBeInTheDocument())
    expect(monitorCalls).toBe(2)
  })
})

describe('incidents section', () => {
  const incidentsUrl = 'GET /api/monitors/7/incidents?limit=10'
  const incident: Incident = {
    id: 5,
    monitorId: 7,
    monitorName: 'Shop',
    open: true,
    startedAt: '2026-12-01T10:00:00Z',
    resolvedAt: null,
    downRegions: 2,
    requiredRegions: 2,
    cause: 'Connection refused',
    reopenCount: 0,
    lastReopenedAt: null,
    acknowledgedAt: null,
    acknowledgedBy: null,
  }

  it("lists the monitor's incidents and lets an admin acknowledge one", async () => {
    let current = incident
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['DOWN', 5000, 'Connection refused']])),
      [incidentsUrl]: () => Response.json([current]),
      'POST /api/incidents/5/acknowledge': () => {
        current = { ...incident, acknowledgedAt: '2026-12-01T10:05:00Z', acknowledgedBy: 'admin' }
        return Response.json(current)
      },
    })

    renderAt('/monitors/7')

    const section = await screen.findByRole('region', { name: 'Incidents' })
    expect(await within(section).findByText('Ongoing')).toBeInTheDocument()
    expect(within(section).queryByRole('link', { name: 'Shop' })).not.toBeInTheDocument()
    fireEvent.click(within(section).getByRole('button', { name: 'Acknowledge' }))
    expect(await within(section).findByText(/Acknowledged by admin at/)).toBeInTheDocument()
  })

  it('keeps the incidents and the 409 message when the reload after it fails', async () => {
    let incidentLoads = 0
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['DOWN', 5000, 'Connection refused']])),
      [incidentsUrl]: () =>
        incidentLoads++ === 0 ? Response.json([incident]) : Response.json({ detail: 'boom' }, { status: 500 }),
      'POST /api/incidents/5/acknowledge': () =>
        Response.json({ detail: 'Incident 5 is already resolved' }, { status: 409 }),
    })

    renderAt('/monitors/7')
    const section = await screen.findByRole('region', { name: 'Incidents' })
    fireEvent.click(await within(section).findByRole('button', { name: 'Acknowledge' }))

    expect(await within(section).findByText("Couldn't refresh incidents. Showing the last loaded ones.")).toBeInTheDocument()
    expect(incidentLoads).toBe(2)
    expect(within(section).getByRole('alert')).toHaveTextContent(
      "This incident could not be acknowledged because its state changed or it no longer exists.",
    )
    expect(within(section).getByText('Connection refused')).toBeInTheDocument()
    expect(within(section).getByText('Ongoing')).toBeInTheDocument()
    expect(within(section).queryByText("Couldn't load incidents.")).not.toBeInTheDocument()
  })

  it('says when the monitor has had no incidents', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['UP', 100]])),
    })

    renderAt('/monitors/7')

    const section = await screen.findByRole('region', { name: 'Incidents' })
    expect(within(section).getByText('No incidents for this monitor yet.')).toBeInTheDocument()
  })

  it("still shows the monitor when its incidents can't be loaded", async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['UP', 100]])),
      [incidentsUrl]: () => Response.json({ detail: 'boom' }, { status: 500 }),
    })

    renderAt('/monitors/7')

    expect(await screen.findByText("Couldn't load incidents.")).toBeInTheDocument()
    expect(stat('Average response')).toBe('100 ms')
  })
})

describe('pause and resume', () => {
  it('reads the monitor fresh and sends every field back with only enabled changed', async () => {
    const tcp: Monitor = { ...shop, type: 'TCP', target: 'db:5432', expectedStatus: 201 }
    let stored: Monitor = tcp
    let getCount = 0
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => {
        getCount++
        if (getCount === 2) {
          stored = { ...stored, name: 'Database (renamed)', timeoutMs: 2000 }
        }
        return Response.json(stored)
      },
      'PUT /api/monitors/7': (init) => {
        stored = { ...stored, ...JSON.parse(init?.body as string) }
        return Response.json(stored)
      },
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Pause' }))

    await waitFor(() => expect(calls(fetchMock, 'PUT /api/monitors/7')).toHaveLength(1))
    expect(JSON.parse(calls(fetchMock, 'PUT /api/monitors/7')[0][1]?.body as string)).toEqual({
      name: 'Database (renamed)',
      type: 'TCP',
      target: 'db:5432',
      intervalSeconds: 60,
      timeoutMs: 2000,
      expectedStatus: 201,
      enabled: false,
      onStatusPage: false,
    })
    expect(await screen.findByRole('button', { name: 'Resume' })).toBeInTheDocument()
  })

  it('resumes a paused monitor', async () => {
    let enabled = false
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json({ ...shop, enabled }),
      'PUT /api/monitors/7': (init) => {
        enabled = JSON.parse(init?.body as string).enabled
        return Response.json({ ...shop, enabled })
      },
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Resume' }))

    expect(await screen.findByRole('button', { name: 'Pause' })).toBeInTheDocument()
    expect(JSON.parse(calls(fetchMock, 'PUT /api/monitors/7')[0][1]?.body as string).enabled).toBe(true)
    expect('expectedStatus' in JSON.parse(calls(fetchMock, 'PUT /api/monitors/7')[0][1]?.body as string)).toBe(false)
  })

  it('shows a 403 instead of failing silently', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(shop),
      'PUT /api/monitors/7': () => new Response(null, { status: 403 }),
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Pause' }))

    expect(await screen.findByRole('alert')).toHaveTextContent("You don't have permission to change monitors.")
  })
})

describe('delete', () => {
  it('asks first, says what else is deleted, and starts on Cancel', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }))

    const panel = screen.getByRole('group', { name: /^Delete “Shop”\?/ })
    expect(panel).toHaveTextContent('This also deletes all of its check results. This can\'t be undone.')
    expect(within(panel).getByRole('button', { name: 'Cancel' })).toHaveFocus()

    fireEvent.click(within(panel).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('group', { name: /^Delete “Shop”\?/ })).not.toBeInTheDocument()
    expect(calls(fetchMock, 'DELETE /api/monitors/7')).toHaveLength(0)
  })

  it('deletes and goes back to the list after confirming', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json([]),
      'DELETE /api/monitors/7': () => new Response(null, { status: 204 }),
      'GET /api/monitors': () => Response.json([]),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }))
    fireEvent.click(screen.getByRole('button', { name: 'Delete monitor' }))

    expect(await screen.findByText('No monitors yet')).toBeInTheDocument()
    expect(calls(fetchMock, 'DELETE /api/monitors/7')).toHaveLength(1)
  })

  it('shows names with quotes, markup and other characters as plain text', async () => {
    const odd = 'Say "hi" <img src=x onerror=alert(1)> & ünïcødé 🚀'
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json({ ...shop, name: odd }),
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }))

    const question = document.getElementById('delete-question')!
    expect(question.textContent).toBe(
      `Delete “${odd}”? This also deletes all of its check results. This can't be undone.`,
    )
    expect(question.querySelector('img')).toBeNull()
    expect(document.querySelectorAll('img')).toHaveLength(0)
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(odd)
    expect(screen.getByRole('group', { name: `Delete “${odd}”? This also deletes all of its check results. This can't be undone.` })).toBeInTheDocument()
  })
})

describe('when the monitor is deleted somewhere else', () => {
  it('shows "Monitor not found" on the next refresh and stops refreshing', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let deleted = false
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () =>
        deleted ? Response.json({ detail: 'Monitor 7 not found' }, { status: 404 }) : Response.json(shop),
      [resultsUrl]: () =>
        deleted ? Response.json({ detail: 'Monitor 7 not found' }, { status: 404 }) : Response.json([]),
    })

    renderAt('/monitors/7')
    expect(await screen.findByRole('heading', { name: 'Shop' })).toBeInTheDocument()

    deleted = true
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(await screen.findByRole('heading', { name: 'Monitor not found' })).toBeInTheDocument()

    const requestsSoFar = calls(fetchMock, 'GET /api/monitors/7').length
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS * 5)
    })
    expect(calls(fetchMock, 'GET /api/monitors/7')).toHaveLength(requestsSoFar)
  })

  it('shows "Monitor not found" when Pause finds it already gone', async () => {
    let deleted = false
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () =>
        deleted ? Response.json({ detail: 'Monitor 7 not found' }, { status: 404 }) : Response.json(shop),
      [resultsUrl]: () => Response.json([]),
    })

    renderAt('/monitors/7')
    const pause = await screen.findByRole('button', { name: 'Pause' })
    deleted = true
    fireEvent.click(pause)

    expect(await screen.findByRole('heading', { name: 'Monitor not found' })).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('shows "Monitor not found" when Delete finds it already gone', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json([]),
      'DELETE /api/monitors/7': () => Response.json({ detail: 'Monitor 7 not found' }, { status: 404 }),
    })

    renderAt('/monitors/7')
    fireEvent.click(await screen.findByRole('button', { name: 'Delete' }))
    fireEvent.click(screen.getByRole('button', { name: 'Delete monitor' }))

    expect(await screen.findByRole('heading', { name: 'Monitor not found' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Back to monitors' })).toBeInTheDocument()
  })
})

describe('refreshing', () => {
  it('reloads every 30 seconds without overlapping loads', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let resultCalls = 0
    const slowResults = gate()
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: async () => {
        resultCalls++
        if (resultCalls === 2) {
          await slowResults.wait()
          return Response.json(results([['UP', 150]]))
        }
        return Response.json(results([['UP', 100]]))
      },
    })

    renderAt('/monitors/7')
    expect(await screen.findByRole('heading', { name: 'Shop' })).toBeInTheDocument()
    await waitFor(() => expect(stat('Average response')).toBe('100 ms'))
    expect(resultCalls).toBe(1)

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(resultCalls).toBe(2)

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS * 2 + 1000)
    })
    expect(resultCalls).toBe(2)

    await act(async () => {
      slowResults.open()
    })
    await waitFor(() => expect(stat('Average response')).toBe('150 ms'))

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(resultCalls).toBe(3)
  })
})
