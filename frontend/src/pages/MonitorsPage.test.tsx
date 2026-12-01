import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import type { Incident } from '../api/incidents.ts'
import type { CheckResult, Monitor } from '../api/monitors.ts'
import { MAX_PARALLEL_REQUESTS } from '../monitors/loadMonitors.ts'
import { gate, inMinutes, mockApi, saveSession } from '../test/mockApi.ts'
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
    ...overrides,
  }
}

// `statuses` is newest first, like the backend sends them; one minute apart
function results(statuses: ('UP' | 'DOWN')[], responseTimeMs = 120): CheckResult[] {
  const newest = Date.parse('2026-11-28T12:00:00Z')
  return statuses.map((status, i) => ({
    checkedAt: new Date(newest - i * 60_000).toISOString(),
    status,
    responseTimeMs,
    statusCode: status === 'UP' ? 200 : null,
    error: status === 'UP' ? null : 'Connection refused',
  }))
}

const resultsUrl = (id: number) => `GET /api/monitors/${id}/results?limit=30`

function renderLoggedIn() {
  saveSession('t', inMinutes(30))
  return render(
    <MemoryRouter initialEntries={['/']}>
      <App />
    </MemoryRouter>,
  )
}

function row(name: string): HTMLElement {
  return screen.getByText(name).closest('li')!
}

function tile(label: string): string | null {
  const summary = screen.getByRole('region', { name: 'Current status' })
  return within(summary).getByText(label).nextElementSibling?.textContent ?? null
}

describe('monitor list', () => {
  it('shows each monitor with its status, details, bars and success rate', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () =>
        Response.json([
          monitor(1, { name: 'API' }),
          monitor(2, { name: 'Database', type: 'TCP', intervalSeconds: 300 }),
          monitor(3, { name: 'Old site', enabled: false }),
          monitor(4, { name: 'New site' }),
        ]),
      [resultsUrl(1)]: () => Response.json(results(['UP', 'UP', 'DOWN', 'UP'], 182)),
      [resultsUrl(2)]: () => Response.json(results(['DOWN', 'DOWN'], 3)),
      [resultsUrl(3)]: () => Response.json(results(['UP'])),
      [resultsUrl(4)]: () => Response.json([]),
    })

    renderLoggedIn()

    expect(await screen.findByText('API')).toBeInTheDocument()

    expect(row('API')).toHaveTextContent('Up · HTTP · every 1 min · 182 ms')
    expect(row('API')).toHaveTextContent('75%of last 4 checks')
    expect(within(row('API')).getByRole('img')).toHaveAccessibleName('Last 4 checks: 3 up, 1 down')

    expect(row('Database')).toHaveTextContent('Down · TCP · every 5 min · 3 ms')
    expect(row('Database')).toHaveTextContent('0%of last 2 checks')

    expect(row('Old site')).toHaveTextContent('Paused')
    expect(row('Old site')).toHaveTextContent('100%of last 1 check')
    expect(row('Old site')).not.toHaveTextContent('1 checks')
    expect(row('New site')).toHaveTextContent('Pending · HTTP · every 1 min')
    expect(within(row('New site')).getByRole('img')).toHaveAccessibleName('No checks yet')
  })

  it('always draws 30 slots, oldest check on the left', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'API' })]),
      // newest first: the latest check failed
      [resultsUrl(1)]: () => Response.json(results(['DOWN', 'UP', 'UP'])),
    })

    renderLoggedIn()
    await screen.findByText('API')

    const beats = within(row('API')).getByRole('img').querySelectorAll('.beat')
    expect(beats).toHaveLength(30)
    expect(beats[27]).toHaveClass('up')
    expect(beats[28]).toHaveClass('up')
    expect(beats[29]).toHaveClass('down')
    expect(beats[0]).toHaveClass('empty')
  })

  it("doesn't rely on the order the results arrive in", async () => {
    const newestFirst = results(['DOWN', 'UP', 'UP'])
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([monitor(1, { name: 'API' })]),
      [resultsUrl(1)]: () => Response.json([...newestFirst].reverse()),
    })

    renderLoggedIn()

    expect(await screen.findByText('API')).toBeInTheDocument()
    expect(row('API')).toHaveTextContent('Down')
  })

  it('counts statuses in the summary, including monitors whose results failed', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () =>
        Response.json([
          monitor(1, { name: 'A' }),
          monitor(2, { name: 'B' }),
          monitor(3, { name: 'C' }),
          monitor(4, { name: 'D', enabled: false }),
          monitor(5, { name: 'E' }),
        ]),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [resultsUrl(2)]: () => Response.json(results(['UP'])),
      [resultsUrl(3)]: () => Response.json({ detail: 'Something broke' }, { status: 500 }),
      [resultsUrl(4)]: () => Response.json([]),
      [resultsUrl(5)]: () => Response.json(results(['DOWN'])),
    })

    renderLoggedIn()
    await screen.findByText('A')

    expect(row('C')).toHaveTextContent('Unknown')
    expect(tile('Up')).toBe('2')
    expect(tile('Down')).toBe('1')
    expect(tile('Paused')).toBe('1')
    expect(tile('Pending')).toBe('0')
    expect(tile('Unknown')).toBe('1')
  })

  it('keeps the same heading while loading and after loading', async () => {
    // The list answer waits for this gate. It exists before the request, so opening it
    // can't happen "too early" (the page sends its request just after it shows Loading).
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

    // the element isn't swapped for a new one when the content changes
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

describe('ongoing incidents in the summary', () => {
  const openCountUrl = 'GET /api/incidents?status=open&limit=500'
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

  it('shows how many incidents are ongoing, linking to the incidents page', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      [resultsUrl(1)]: () => Response.json(results(['DOWN'])),
      [openCountUrl]: () => Response.json([incident, { ...incident, id: 6, monitorId: 8 }]),
    })

    renderLoggedIn()

    const link = await screen.findByRole('link', { name: /Ongoing incidents/ })
    await waitFor(() => expect(link).toHaveTextContent('Ongoing incidents2'))
    expect(link).toHaveAttribute('href', '/incidents')
  })

  it("still shows the monitors when incidents can't be loaded", async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([monitor(1)]),
      [resultsUrl(1)]: () => Response.json(results(['UP'])),
      [openCountUrl]: () => Response.json({ detail: 'boom' }, { status: 500 }),
    })

    renderLoggedIn()

    expect(await screen.findByText('Monitor 1')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Ongoing incidents/ })).toHaveTextContent('Ongoing incidents–')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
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
        return Response.json(results(['DOWN']))
      },
    })

    renderLoggedIn()
    await screen.findByText('API')
    expect(listCalls).toBe(1)

    // the second load starts and gets stuck waiting for results
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(listCalls).toBe(2)

    // more than two more refresh periods pass, but nothing new starts
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS * 2 + 1000)
    })
    expect(listCalls).toBe(2)

    // once the slow load finishes, the next refresh is planned again
    await act(async () => {
      slowResults.open()
    })
    await waitFor(() => expect(row('API')).toHaveTextContent('Down ·'))
    await act(async () => {
      await vi.advanceTimersByTimeAsync(REFRESH_MS)
    })
    expect(listCalls).toBe(3)
  })
})
