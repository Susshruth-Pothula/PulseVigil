import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import App from '../App.tsx'
import { authHeader, gate, inMinutes, mockApi, saveSession } from '../test/mockApi.ts'
import { QUORUM_URL, quorum, quorumPage } from '../test/quorum.ts'

const admin = { username: 'admin', roles: ['ADMIN'] }
const viewer = { username: 'sam', roles: ['VIEWER'] }
const OPEN = { publicRead: true, contact: { email: null, linkedin: null } }

const shop = {
  id: 7,
  name: 'Shop',
  type: 'HTTP',
  target: 'https://shop.internal.example',
  intervalSeconds: 60,
  timeoutMs: 5000,
  expectedStatus: 200,
  paused: false,
  createdAt: '2026-11-28T12:00:00Z',
  updatedAt: '2026-11-28T12:00:00Z',
  latestStatus: 'UP',
  lastCheckedAt: null,
  recentChecks: [],
}

function renderApp(path = '/') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

function settings(body: unknown) {
  return { 'GET /api/public/settings': () => Response.json(body) }
}

function sidebar() {
  return screen.getByRole('complementary')
}

describe('signed out with public read off', () => {
  it('sends you to the login page', async () => {
    mockApi(settings({ publicRead: false, contact: { email: null, linkedin: null } }))

    renderApp('/incidents')

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })

  it('stays private when the settings request fails', async () => {
    mockApi({ 'GET /api/public/settings': () => new Response(null, { status: 500 }) })

    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
  })

  it('stays private when the server cannot be reached', async () => {
    mockApi({
      'GET /api/public/settings': () => {
        throw new TypeError('Failed to fetch')
      },
    })

    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
  })
})

describe('signed out with public read on', () => {
  it('shows the dashboard read only with a Log in button', async () => {
    const fetchMock = mockApi({ ...settings(OPEN), 'GET /api/monitors': () => Response.json([shop]) })

    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Monitors' })).toBeInTheDocument()
    expect(await screen.findByText('Shop')).toBeInTheDocument()
    expect(screen.getByText('Viewing read only')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Log in' })).toHaveAttribute('href', '/login')
    expect(screen.queryByRole('button', { name: 'Log out' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'New monitor' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Edit Shop' })).not.toBeInTheDocument()
    const monitorsCall = fetchMock.mock.calls.find(([url]) => url === '/api/monitors')
    expect(authHeader(monitorsCall?.[1])).toBeNull()
  })

  it('sends a guest who opens an admin page to the login page', async () => {
    mockApi(settings(OPEN))

    renderApp('/monitors/new')

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
  })

  it('brings you back to the page you were on after logging in', async () => {
    mockApi({
      ...settings(OPEN),
      'GET /api/incidents?status=all&limit=100': () => Response.json([]),
      'POST /api/auth/login': () => Response.json({ token: 't1', tokenType: 'Bearer', expiresAt: inMinutes(60) }),
      'GET /api/auth/me': () => Response.json(viewer),
    })
    renderApp('/incidents')
    await screen.findByRole('heading', { name: 'Incidents' })

    fireEvent.click(screen.getByRole('link', { name: 'Log in' }))
    await screen.findByRole('heading', { name: 'Log in' })
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'sam' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'pw' } })
    fireEvent.click(screen.getByRole('button', { name: 'Log in' }))

    expect(await screen.findByRole('heading', { name: 'Incidents' })).toBeInTheDocument()
    expect(screen.getByText('sam')).toBeInTheDocument()
    expect(screen.queryByText('Viewing read only')).not.toBeInTheDocument()
  })

  it('keeps you on the page as a guest after logging out and loads it again without the session', async () => {
    saveSession('t1', inMinutes(30))
    const fetchMock = mockApi({
      ...settings(OPEN),
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([shop]),
    })
    renderApp('/')
    await screen.findByRole('link', { name: 'Edit Shop' })
    const loadsBefore = fetchMock.mock.calls.filter(([url]) => url === '/api/monitors').length

    fireEvent.click(screen.getByRole('button', { name: 'Log out' }))

    expect(await screen.findByText('Viewing read only')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Monitors' })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Edit Shop' })).not.toBeInTheDocument()
    await waitFor(() =>
      expect(fetchMock.mock.calls.filter(([url]) => url === '/api/monitors').length).toBeGreaterThan(loadsBefore),
    )
    const lastLoad = fetchMock.mock.calls.filter(([url]) => url === '/api/monitors').at(-1)
    expect(authHeader(lastLoad?.[1])).toBeNull()
  })

  it("doesn't show a guest an answer that was still on its way when you logged out", async () => {
    saveSession('t1', inMinutes(30))
    const slow = gate()
    let signedIn: AbortSignal | null | undefined
    mockApi({
      ...settings(OPEN),
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => Response.json([shop]),
      [QUORUM_URL]: async (init) => {
        if (authHeader(init) === null) return Response.json(quorumPage([quorum(7, ['UP'])], { regions: ['local'] }))
        signedIn = init?.signal
        await slow.wait()
        return Response.json(quorumPage([quorum(7, ['DOWN'])], { regions: ['local'] }))
      },
    })
    renderApp('/')
    await waitFor(() => expect(signedIn).toBeDefined())

    fireEvent.click(screen.getByRole('button', { name: 'Log out' }))
    expect(await screen.findByText('1 of 1 up')).toBeInTheDocument()
    expect(signedIn?.aborted).toBe(true)

    await act(async () => slow.open())
    expect(screen.getByText('1 of 1 up')).toBeInTheDocument()
    expect(screen.queryByText('1 of 1 down')).not.toBeInTheDocument()
  })
})

describe('signed in', () => {
  it('shows who you are, your role and Log out', async () => {
    saveSession('t1', inMinutes(30))
    mockApi({ ...settings(OPEN), 'GET /api/auth/me': () => Response.json(admin), 'GET /api/monitors': () => Response.json([]) })

    renderApp('/')

    await screen.findByRole('heading', { name: 'Monitors' })
    expect(sidebar()).toHaveTextContent('Signed in as admin')
    expect(screen.getByText('ADMIN')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Log out' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'New monitor' })).toHaveAttribute('href', '/monitors/new')
    expect(screen.queryByText('Viewing read only')).not.toBeInTheDocument()
  })

  it('marks the page you are on in the sidebar', async () => {
    saveSession('t1', inMinutes(30))
    mockApi({
      'GET /api/auth/me': () => Response.json(viewer),
      'GET /api/incidents?status=all&limit=100': () => Response.json([]),
    })

    renderApp('/incidents')

    await screen.findByRole('heading', { name: 'Incidents' })
    expect(screen.getByRole('link', { name: /^Incidents/ })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('link', { name: /^Monitors/ })).not.toHaveAttribute('aria-current')
  })
})
