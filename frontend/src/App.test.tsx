import { act, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from './App.tsx'
import { apiFetch, sessionStore } from './api/client.ts'
import { apiCalls, authHeader, inMinutes, mockApi, saveSession } from './test/mockApi.ts'

const admin = { username: 'admin', roles: ['ADMIN'] }

function renderApp(path = '/') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

function fillAndSubmit(username: string, password: string) {
  fireEvent.change(screen.getByLabelText('Username'), { target: { value: username } })
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: 'Log in' }))
}

describe('logging in', () => {
  it('sends you to the login page when you are not logged in', async () => {
    mockApi({})

    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
  })

  it('logs in, loads the account and shows the dashboard shell', async () => {
    const fetchMock = mockApi({
      'POST /api/auth/login': () => Response.json({ token: 't1', tokenType: 'Bearer', expiresAt: inMinutes(60) }),
      'GET /api/auth/me': (init) =>
        authHeader(init) === 'Bearer t1' ? Response.json(admin) : new Response(null, { status: 401 }),
    })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Log in' })

    fillAndSubmit('admin', 'correct-password')

    expect(await screen.findByRole('heading', { name: 'Monitors' })).toBeInTheDocument()
    expect(screen.getByText('admin')).toBeInTheDocument()
    expect(screen.getByText('ADMIN')).toBeInTheDocument()
    expect(sessionStore.get()?.token).toBe('t1')
    expect(JSON.parse(apiCalls(fetchMock)[0][1]?.body as string)).toEqual({
      username: 'admin',
      password: 'correct-password',
    })
  })

  it('shows the backend message for a wrong password', async () => {
    const fetchMock = mockApi({
      'POST /api/auth/login': () => Response.json({ detail: 'Invalid username or password' }, { status: 401 }),
    })
    renderApp('/login')

    fillAndSubmit('admin', 'wrong')

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid username or password')
    expect(screen.getByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(sessionStore.get()).toBeNull()
    expect(apiCalls(fetchMock)).toHaveLength(1)
  })

  it("says so when the server can't be reached", async () => {
    mockApi({
      'POST /api/auth/login': () => {
        throw new TypeError('Failed to fetch')
      },
    })
    renderApp('/login')

    fillAndSubmit('admin', 'pw')

    expect(await screen.findByRole('alert')).toHaveTextContent("Can't reach the server. Try again.")
  })

  it('checks for empty fields before sending anything', async () => {
    const fetchMock = mockApi({})
    renderApp('/login')

    fireEvent.click(await screen.findByRole('button', { name: 'Log in' }))

    expect(screen.getByText('Enter your username')).toBeInTheDocument()
    expect(screen.getByText('Enter your password')).toBeInTheDocument()
    expect(apiCalls(fetchMock)).toHaveLength(0)
  })

  it('disables the button while waiting for the answer', async () => {
    mockApi({ 'POST /api/auth/login': () => new Promise<Response>(() => {}) })
    renderApp('/login')

    fillAndSubmit('admin', 'pw')

    expect(await screen.findByRole('button', { name: 'Logging in...' })).toBeDisabled()
  })

  it("doesn't stay half logged in when the account can't be loaded", async () => {
    mockApi({
      'POST /api/auth/login': () => Response.json({ token: 't1', tokenType: 'Bearer', expiresAt: inMinutes(60) }),
      'GET /api/auth/me': () => new Response(null, { status: 500 }),
    })
    renderApp('/login')

    fillAndSubmit('admin', 'correct-password')

    expect(await screen.findByRole('alert')).toHaveTextContent(
      "You logged in, but your account couldn't be loaded. Try again.",
    )
    expect(screen.getByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(sessionStore.get()).toBeNull()
  })
})

describe('staying logged in', () => {
  it('picks up a saved session after a refresh', async () => {
    saveSession('saved', inMinutes(30))
    mockApi({ 'GET /api/auth/me': () => Response.json({ username: 'viewer1', roles: ['VIEWER'] }) })

    renderApp('/')

    expect(await screen.findByRole('heading', { name: 'Monitors' })).toBeInTheDocument()
    expect(screen.getByText('viewer1')).toBeInTheDocument()
    expect(screen.getByText('VIEWER')).toBeInTheDocument()
  })

  it('drops a saved session that already expired', async () => {
    saveSession('old', inMinutes(-5))
    const fetchMock = mockApi({})

    renderApp('/')

    expect(await screen.findByText('Your session expired. Log in again.')).toBeInTheDocument()
    expect(apiCalls(fetchMock)).toHaveLength(0)
    expect(sessionStore.get()).toBeNull()
  })

  it('logs out', async () => {
    saveSession('saved', inMinutes(30))
    mockApi({ 'GET /api/auth/me': () => Response.json(admin) })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Monitors' })

    fireEvent.click(screen.getByRole('button', { name: 'Log out' }))

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(screen.queryByText('Your session expired. Log in again.')).not.toBeInTheDocument()
    expect(sessionStore.get()).toBeNull()
  })
})

describe('when the session ends', () => {
  it('goes back to login when an API request gets 401', async () => {
    saveSession('revoked', inMinutes(30))
    mockApi({
      'GET /api/auth/me': () => Response.json(admin),
      'GET /api/monitors': () => new Response(null, { status: 401 }),
    })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Monitors' })

    await act(async () => {
      await apiFetch('/api/monitors').catch(() => {})
    })

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(screen.getByText('Your session expired. Log in again.')).toBeInTheDocument()
    expect(sessionStore.get()).toBeNull()
  })

  it('logs out on its own when the token expiry time passes', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    saveSession('short', new Date(Date.now() + 2_000).toISOString())
    mockApi({ 'GET /api/auth/me': () => Response.json(admin) })
    renderApp('/')
    await screen.findByRole('heading', { name: 'Monitors' })

    await act(async () => {
      vi.advanceTimersByTime(2_500)
    })

    expect(await screen.findByRole('heading', { name: 'Log in' })).toBeInTheDocument()
    expect(screen.getByText('Your session expired. Log in again.')).toBeInTheDocument()
  })
})
