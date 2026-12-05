import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import type { Incident } from '../api/incidents.ts'
import type { CheckResult, Monitor } from '../api/monitors.ts'
import type { MonitorUptime, Slo } from '../api/uptime.ts'
import { formatTime } from '../incidents/format.ts'
import { gate, inMinutes, mockApi, noUptime, saveSession } from '../test/mockApi.ts'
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
  inMaintenance: false,
}

const resultsUrl = 'GET /api/monitors/7/results?limit=200'

// newest first, one minute apart
function results(list: [('UP' | 'DOWN'), number, string?][]): CheckResult[] {
  const newest = Date.parse('2026-11-29T12:00:00Z')
  return list.map(([status, ms, error], i) => ({
    checkedAt: new Date(newest - i * 60_000).toISOString(),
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
  return screen.getByText(label).nextElementSibling?.textContent ?? null
}

function calls(fetchMock: ReturnType<typeof mockApi>, key: string) {
  return fetchMock.mock.calls.filter(([url, init]) => `${init?.method ?? 'GET'} ${url}` === key)
}

describe('monitor detail page', () => {
  it('shows the monitor, its status, stats and chart', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors/7': () => Response.json(shop),
      [resultsUrl]: () => Response.json(results([['DOWN', 5000, 'Timed out after 5000 ms'], ['UP', 300], ['UP', 100]])),
    })

    renderAt('/monitors/7')

    expect(await screen.findByRole('heading', { name: 'Shop' })).toBeInTheDocument()
    expect(screen.getByText(/HTTP · every 1 min ·/)).toHaveTextContent('https://shop.example.com')
    expect(screen.getByText('Down', { selector: '.status-pill' })).toBeInTheDocument()
    expect(screen.getByText('Last check failed: Timed out after 5000 ms')).toBeInTheDocument()
    expect(stat('Latest response')).toBe('5000 ms')
    expect(stat('Average response')).toBe('200 ms')
    expect(screen.queryByText('Success rate')).not.toBeInTheDocument()
    expect(screen.getByRole('group', { name: /Response time chart for the last 3 checks/ })).toBeInTheDocument()
  })

  it('opens from the monitor name in the list', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([shop]),
      'GET /api/monitors/7/results?limit=30': () => Response.json([]),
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
        // 30d and 90d reach further back than raw results are kept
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

  it('shows uptime for every window and per region', async () => {
    mockApi(routes(() => Response.json(uptime())))

    renderAt('/monitors/7')

    expect(await screen.findByText('Uptime 24h')).toBeInTheDocument()
    expect(stat('Uptime 24h')).toBe('99.95%')
    expect(stat('Uptime 7d')).toBe('100%')
    expect(stat('Uptime 30d')).toBe('99.95%')
    expect(stat('Uptime 90d')).toBe('No data')
    expect(screen.getByText(/Per region, 24h:/)).toHaveTextContent('eu-central 100% · us-east 99.9%')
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

    expect(await screen.findByText('Uptime 24h')).toBeInTheDocument()
    expect(screen.queryByText(/whole hours/)).not.toBeInTheDocument()
  })

  it('shows a met SLO with the error budget left', async () => {
    mockApi(routes(() => Response.json(uptime())))

    renderAt('/monitors/7')

    await screen.findByText('Uptime 24h')
    expect(slo()).toHaveTextContent('SLO: 99.9% over 30d')
    expect(within(slo()).getByText('Met')).toBeInTheDocument()
    expect(slo()).toHaveTextContent('Uptime 30d: 99.95%')
    expect(slo()).toHaveTextContent('Error budget left50%')
    expect(budgetFill()).toHaveStyle({ width: '50%' })
    expect(slo()).toHaveTextContent('About 21.6 of 43.2 min downtime budget used (an estimate')
  })

  it('shows an overspent budget as negative, with an empty bar that says why', async () => {
    mockApi(routes(() => Response.json(uptime({ uptime: 99.8, met: false, errorBudgetRemaining: -1, usedDowntimeMinutes: 86.4 }))))

    renderAt('/monitors/7')

    await screen.findByText('Uptime 24h')
    expect(within(slo()).getByText('Not met')).toBeInTheDocument()
    expect(slo()).toHaveTextContent('Error budget left-100% (overspent)')
    expect(budgetFill()).toHaveStyle({ width: '0%' })
    expect(budgetFill()).toHaveClass('overspent')
  })

  it('shows No data yet without saying the SLO was met or missed', async () => {
    mockApi(routes(() => Response.json(noUptime(7))))

    renderAt('/monitors/7')

    await screen.findByText('Uptime 24h')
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
    expect(stat('Latest response')).toBe('100 ms')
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
    expect(stat('Latest response')).toBe('100 ms')
    expect(screen.queryByText("Couldn't load uptime.")).not.toBeInTheDocument()
  })

  // it's read from the monitor on every refresh, never worked out from its status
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
    // the monitor's own page doesn't link to itself
    expect(within(section).queryByRole('link', { name: 'Shop' })).not.toBeInTheDocument()
    fireEvent.click(within(section).getByRole('button', { name: 'Acknowledge' }))
    expect(await within(section).findByText(/Acknowledged by admin at/)).toBeInTheDocument()
  })

  // regression: the list (and with it the acknowledge message) used to be replaced by
  // "Couldn't load incidents." when the reload after a 409 failed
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
    expect(screen.getByText('Up', { selector: '.status-pill' })).toBeInTheDocument()
  })
})

describe('pause and resume', () => {
  it('reads the monitor fresh and sends every field back with only enabled changed', async () => {
    // a TCP monitor with an expected status set through the API: the form would drop it, this mustn't
    const tcp: Monitor = { ...shop, type: 'TCP', target: 'db:5432', expectedStatus: 201 }
    // what the server has stored; the first read is the page load
    let stored: Monitor = tcp
    let getCount = 0
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors/7': () => {
        getCount++
        if (getCount === 2) {
          // someone renamed it after the page loaded; the fresh read must pick that up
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
    })
    // the page reloads and now offers Resume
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
    // exactly the name, character for character, between the outer quotes
    expect(question.textContent).toBe(
      `Delete “${odd}”? This also deletes all of its check results. This can't be undone.`,
    )
    // the markup in the name stayed text: no element was created from it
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

    // no more requests for it, however long the page stays open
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
    await waitFor(() => expect(stat('Latest response')).toBe('100 ms'))
    expect(resultCalls).toBe(1)

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(resultCalls).toBe(2) // the second load starts and hangs

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS * 2 + 1000)
    })
    expect(resultCalls).toBe(2) // nothing new while it's still running

    await act(async () => {
      slowResults.open()
    })
    await waitFor(() => expect(stat('Latest response')).toBe('150 ms'))

    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(resultCalls).toBe(3)
  })
})
