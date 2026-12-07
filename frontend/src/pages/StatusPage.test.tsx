import { act, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import type { DayUptime, PublicService, PublicStatus } from '../api/status.ts'
import { formatDay } from '../status/overall.ts'
import { FakeWebSocket } from '../test/fakeSocket.ts'
import { authHeader, inMinutes, mockApi, saveSession } from '../test/mockApi.ts'
import { STATUS_REFRESH_MS } from './StatusPage.tsx'

const STATUS = 'GET /api/public/status'

function days(values: (number | null)[]): DayUptime[] {
  const start = Date.parse('2026-09-09T00:00:00Z')
  return values.map((uptime, i) => ({ date: new Date(start + i * 86_400_000).toISOString().slice(0, 10), uptime }))
}

function service(name: string, overrides: Partial<PublicService> = {}): PublicService {
  return { name, status: 'OPERATIONAL', uptime90d: 99.95, days: days([100, 100, 99.5, null, 42]), ...overrides }
}

function publicStatus(overrides: Partial<PublicStatus> = {}): PublicStatus {
  return {
    title: 'Acme status',
    overall: 'OPERATIONAL',
    updatedAt: '2026-12-07T12:00:00Z',
    monitors: [service('Website'), service('API')],
    maintenance: [],
    incidents: [],
    ...overrides,
  }
}

function renderStatus() {
  return render(
    <MemoryRouter initialEntries={['/status']}>
      <App />
    </MemoryRouter>,
  )
}

function banner(): string | null {
  return document.querySelector('.status-banner')?.textContent ?? null
}

describe('public status page', () => {
  it('shows without logging in and never sends a token', async () => {
    const fetchMock = mockApi({ [STATUS]: () => Response.json(publicStatus()) })

    renderStatus()

    expect(await screen.findByRole('heading', { name: 'Acme status' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Log in' })).not.toBeInTheDocument()
    const [, init] = fetchMock.mock.calls[0]
    expect(authHeader(init)).toBeNull()
    expect(init?.credentials).toBe('omit')
    expect(FakeWebSocket.instances).toHaveLength(0)
  })

  it("doesn't send the token even when someone is logged in", async () => {
    saveSession('secret-token', inMinutes(30))
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json({ username: 'admin', roles: ['ADMIN'] }),
      [STATUS]: () => Response.json(publicStatus()),
    })

    renderStatus()
    await screen.findByRole('heading', { name: 'Acme status' })

    const statusCall = fetchMock.mock.calls.find(([url]) => String(url) === '/api/public/status')!
    expect(authHeader(statusCall[1])).toBeNull()
  })

  it('lists each service with its status, uptime and daily bars', async () => {
    mockApi({
      [STATUS]: () =>
        Response.json(
          publicStatus({
            overall: 'PARTIAL_OUTAGE',
            monitors: [
              service('Website'),
              service('API', { status: 'DOWN', uptime90d: 97.5 }),
              service('Search', { status: 'NO_DATA', uptime90d: null }),
              service('Billing', { status: 'MAINTENANCE' }),
            ],
          }),
        ),
    })

    renderStatus()

    const list = await screen.findByRole('list', { name: 'Services' })
    const rows = within(list).getAllByRole('listitem')
    expect(rows.map((row) => row.querySelector('.status-pill')?.textContent)).toEqual([
      'Operational',
      'Down',
      'No recent data',
      'Maintenance',
    ])
    expect(rows[0]).toHaveTextContent('99.95% uptime')
    expect(rows[1]).toHaveTextContent('97.5% uptime')
    expect(rows[2]).toHaveTextContent('No data')
    expect(within(rows[0]).getByRole('group')).toHaveAccessibleName(
      'Website, daily uptime. Last 5 days: 2 fully up, 2 with downtime, 1 without data. Use the left and right arrow keys to read each day.',
    )
    expect(banner()).toBe('Partial outage')
  })

  it('reads each day with the keyboard', async () => {
    mockApi({ [STATUS]: () => Response.json(publicStatus({ monitors: [service('Website')] })) })
    renderStatus()
    const bars = await screen.findByRole('group', { name: /Website, daily uptime/ })
    const readout = () => document.querySelector('.day-readout')?.textContent

    act(() => bars.focus())
    expect(readout()).toBe(`${formatDay('2026-09-13')}: 42% up`)

    fireEvent.keyDown(bars, { key: 'ArrowLeft' })
    expect(readout()).toBe(`${formatDay('2026-09-12')}: no data`)

    fireEvent.keyDown(bars, { key: 'Home' })
    expect(readout()).toBe(`${formatDay('2026-09-09')}: 100% up`)
    fireEvent.keyDown(bars, { key: 'ArrowLeft' })
    expect(readout()).toBe(`${formatDay('2026-09-09')}: 100% up`)

    fireEvent.keyDown(bars, { key: 'End' })
    expect(readout()).toBe(`${formatDay('2026-09-13')}: 42% up`)
  })

  it('shows maintenance and past incidents', async () => {
    mockApi({
      [STATUS]: () =>
        Response.json(
          publicStatus({
            maintenance: [
              { title: 'Database upgrade', startsAt: '2026-12-08T22:00:00Z', endsAt: '2026-12-08T23:00:00Z', monitors: ['Website', 'API'] },
            ],
            incidents: [
              { monitor: 'API', startedAt: '2026-12-07T10:00:00Z', resolvedAt: null },
              { monitor: 'Website', startedAt: '2026-12-01T10:00:00Z', resolvedAt: '2026-12-01T10:12:00Z' },
            ],
          }),
        ),
    })

    renderStatus()

    const maintenance = await screen.findByRole('region', { name: 'Maintenance' })
    expect(maintenance).toHaveTextContent('Database upgrade')
    expect(maintenance).toHaveTextContent('Website, API')
    const incidents = screen.getByRole('region', { name: 'Past incidents' })
    const items = within(incidents).getAllByRole('listitem')
    expect(items[0]).toHaveTextContent('API')
    expect(items[0]).toHaveTextContent('Ongoing since')
    expect(items[1]).toHaveTextContent('down for 12 min')
  })

  it('says when there were no incidents and leaves out an empty maintenance section', async () => {
    mockApi({ [STATUS]: () => Response.json(publicStatus()) })

    renderStatus()

    expect(await screen.findByText('No incidents in the last 30 days.')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Maintenance' })).not.toBeInTheDocument()
  })

  it('says so when nothing is listed yet', async () => {
    mockApi({ [STATUS]: () => Response.json(publicStatus({ overall: 'NONE', monitors: [] })) })

    renderStatus()

    expect(await screen.findByText('No services are listed yet')).toBeInTheDocument()
    expect(screen.queryByRole('list', { name: 'Services' })).not.toBeInTheDocument()
  })

  it('shows an error when the status cannot be loaded', async () => {
    mockApi({ [STATUS]: () => new Response(null, { status: 500 }) })

    renderStatus()

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't load the status.")
  })

  it('refreshes every minute and keeps the last status if a refresh fails', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    let calls = 0
    mockApi({
      [STATUS]: () => {
        calls += 1
        if (calls === 1) return Response.json(publicStatus())
        if (calls === 2) return new Response(null, { status: 503 })
        return Response.json(publicStatus({ overall: 'MAJOR_OUTAGE' }))
      },
    })
    renderStatus()
    await screen.findByText('All systems operational')

    await act(() => vi.advanceTimersByTimeAsync(STATUS_REFRESH_MS))
    expect(await screen.findByText(/Couldn't refresh/)).toBeInTheDocument()
    expect(banner()).toBe('All systems operational')

    await act(() => vi.advanceTimersByTimeAsync(STATUS_REFRESH_MS))
    expect(await screen.findByText('Major outage')).toBeInTheDocument()
    expect(screen.queryByText(/Couldn't refresh/)).not.toBeInTheDocument()
    expect(calls).toBe(3)
  })

  it('can be opened from the login page', async () => {
    mockApi({})
    render(
      <MemoryRouter initialEntries={['/login']}>
        <App />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('link', { name: 'View status' })).toHaveAttribute('href', '/status')
  })
})
