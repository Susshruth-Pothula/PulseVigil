import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import App from '../App.tsx'
import type { Incident } from '../api/incidents.ts'
import { inMinutes, mockApi, saveSession } from '../test/mockApi.ts'

const admin = { username: 'admin', roles: ['ADMIN'] }
const viewer = { username: 'viewer1', roles: ['VIEWER'] }

const openUrl = 'GET /api/incidents?status=open&limit=100'
const allUrl = 'GET /api/incidents?status=all&limit=100'

const ongoing: Incident = {
  id: 5,
  monitorId: 7,
  monitorName: 'Shop',
  open: true,
  startedAt: '2026-12-01T10:00:00Z',
  resolvedAt: null,
  downRegions: 3,
  requiredRegions: 2,
  cause: 'Connection refused',
  reopenCount: 2,
  lastReopenedAt: '2026-12-01T10:20:00Z',
  acknowledgedAt: null,
  acknowledgedBy: null,
}

const resolved: Incident = {
  ...ongoing,
  id: 4,
  monitorId: 8,
  monitorName: 'Blog',
  open: false,
  startedAt: '2026-11-30T08:00:00Z',
  resolvedAt: '2026-11-30T08:25:00Z',
  downRegions: 2,
  cause: 'Timed out after 5000 ms',
  reopenCount: 0,
  lastReopenedAt: null,
}

function renderAt(path: string) {
  saveSession('t', inMinutes(30))
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

function calls(fetchMock: ReturnType<typeof mockApi>, key: string) {
  return fetchMock.mock.calls.filter(([url, init]) => `${init?.method ?? 'GET'} ${url}` === key)
}

describe('incidents page', () => {
  it('shows ongoing incidents by default, with what happened', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      [openUrl]: () => Response.json([ongoing]),
    })

    renderAt('/incidents')

    const row = (await screen.findByText('Connection refused')).closest('li')!
    expect(within(row).getByText('Ongoing')).toBeInTheDocument()
    expect(within(row).getByRole('link', { name: 'Shop' })).toHaveAttribute('href', '/monitors/7')
    expect(row).toHaveTextContent('down in 3 regions, 2 needed to confirm')
    expect(row).toHaveTextContent('went down again 2 times after recovering')
    expect(screen.getByRole('button', { name: 'Ongoing' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('shows every incident when switched to All', async () => {
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      [openUrl]: () => Response.json([ongoing]),
      [allUrl]: () => Response.json([ongoing, resolved]),
    })

    renderAt('/incidents')
    await screen.findByText('Connection refused')
    fireEvent.click(screen.getByRole('button', { name: 'All' }))

    const row = (await screen.findByText('Timed out after 5000 ms')).closest('li')!
    expect(within(row).getByText('Resolved')).toBeInTheDocument()
    expect(row).toHaveTextContent('lasted 25 min')
    expect(calls(fetchMock, allUrl)).toHaveLength(1)
  })

  it('says so when nothing is ongoing', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      [openUrl]: () => Response.json([]),
    })

    renderAt('/incidents')

    expect(await screen.findByRole('heading', { name: 'No ongoing incidents' })).toBeInTheDocument()
  })

  it('lets an admin acknowledge an incident', async () => {
    let current = ongoing
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      [openUrl]: () => Response.json([current]),
      'POST /api/incidents/5/acknowledge': () => {
        current = { ...ongoing, acknowledgedAt: '2026-12-01T10:30:00Z', acknowledgedBy: 'admin' }
        return Response.json(current)
      },
    })

    renderAt('/incidents')
    fireEvent.click(await screen.findByRole('button', { name: 'Acknowledge' }))

    expect(await screen.findByText(/Acknowledged by admin at/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Acknowledge' })).not.toBeInTheDocument()
    expect(calls(fetchMock, 'POST /api/incidents/5/acknowledge')).toHaveLength(1)
  })

  it("doesn't offer acknowledge to viewers", async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      [openUrl]: () => Response.json([ongoing]),
    })

    renderAt('/incidents')
    await screen.findByText('Connection refused')

    expect(screen.queryByRole('button', { name: 'Acknowledge' })).not.toBeInTheDocument()
  })

  it('explains a 409 and reloads to show the latest state', async () => {
    let loads = 0
    const fetchMock = mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      // resolved by the detector between the first load and the click
      [openUrl]: () => Response.json(loads++ === 0 ? [ongoing] : []),
      'POST /api/incidents/5/acknowledge': () =>
        Response.json({ detail: 'Incident 5 is already resolved' }, { status: 409 }),
    })

    renderAt('/incidents')
    fireEvent.click(await screen.findByRole('button', { name: 'Acknowledge' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      "This incident could not be acknowledged because its state changed or it no longer exists.",
    )
    expect(await screen.findByRole('heading', { name: 'No ongoing incidents' })).toBeInTheDocument()
    expect(calls(fetchMock, openUrl)).toHaveLength(2)
  })

  it('is reachable from the sidebar', async () => {
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/monitors': () => Response.json([]),
      [openUrl]: () => Response.json([ongoing]),
    })

    renderAt('/')
    fireEvent.click(await screen.findByRole('link', { name: 'Incidents' }))

    expect(await screen.findByRole('heading', { name: 'Incidents', level: 1 })).toBeInTheDocument()
    await waitFor(() => expect(screen.getByText('Connection refused')).toBeInTheDocument())
  })
})
