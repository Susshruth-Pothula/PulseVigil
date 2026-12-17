import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import App from '../App.tsx'
import { FakeWebSocket } from '../test/fakeSocket.ts'
import { inMinutes, mockApi, saveSession } from '../test/mockApi.ts'
import {
  busyRetryDelay,
  GUEST_TIME_LIMIT_CLOSE,
  reconnectDelay,
  TOO_MANY_GUESTS_CLOSE,
  UNAUTHORIZED_CLOSE,
} from './reconnect.ts'

const admin = { username: 'admin', roles: ['ADMIN'] }
const LONGEST_RETRY_MS = 36_000

function dashboardApi(extra: Record<string, () => Response> = {}) {
  return mockApi({
    'GET /api/auth/me': () => Response.json(admin),
    'GET /api/monitors': () => Response.json([]),
    ...extra,
  })
}

async function renderLoggedIn(token = 't1') {
  saveSession(token, inMinutes(30))
  render(
    <MemoryRouter initialEntries={['/']}>
      <App />
    </MemoryRouter>,
  )
  await screen.findByRole('heading', { name: 'Monitors' })
  await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1))
}

function badge(): string | null {
  return document.querySelector('.live-badge')?.textContent ?? null
}

function authOf(socket: FakeWebSocket) {
  return socket.sent.map((message) => JSON.parse(message) as unknown)
}

describe('live connection', () => {
  it('logs in with its first message, never in the URL, and shows when it is live', async () => {
    dashboardApi()
    await renderLoggedIn()

    expect(FakeWebSocket.instances).toHaveLength(1)
    const socket = FakeWebSocket.latest()
    expect(socket.url).toBe(`ws://${window.location.host}/ws/updates`)
    expect(socket.url).not.toContain('t1')
    expect(badge()).toBe('Connecting...')

    act(() => socket.open())
    expect(authOf(socket)).toEqual([{ type: 'auth', token: 't1' }])
    expect(badge()).toBe('Connecting...')

    act(() => socket.receive({ type: 'ready' }))
    expect(badge()).toBe('Live')
  })

  it('reconnects after a dropped connection, waiting longer each time', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    dashboardApi()
    await renderLoggedIn()
    act(() => FakeWebSocket.latest().accept())

    act(() => FakeWebSocket.latest().serverClose(1006))
    expect(badge()).toBe('Reconnecting...')
    expect(FakeWebSocket.instances).toHaveLength(1)

    await act(() => vi.advanceTimersByTimeAsync(790))
    expect(FakeWebSocket.instances).toHaveLength(1)
    await act(() => vi.advanceTimersByTimeAsync(420))
    expect(FakeWebSocket.instances).toHaveLength(2)

    act(() => FakeWebSocket.latest().serverClose(1006))
    await act(() => vi.advanceTimersByTimeAsync(1_500))
    expect(FakeWebSocket.instances).toHaveLength(2)
    await act(() => vi.advanceTimersByTimeAsync(1_000))
    expect(FakeWebSocket.instances).toHaveLength(3)

    act(() => FakeWebSocket.latest().accept())
    expect(badge()).toBe('Live')
    expect(authOf(FakeWebSocket.latest())).toEqual([{ type: 'auth', token: 't1' }])
    act(() => FakeWebSocket.latest().serverClose(4002))
    await act(() => vi.advanceTimersByTimeAsync(1_210))
    expect(FakeWebSocket.instances).toHaveLength(4)
  })

  it("doesn't retry a token the backend refused, but a new login connects again", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    dashboardApi({
      'POST /api/auth/login': () => Response.json({ token: 't2', tokenType: 'Bearer', expiresAt: inMinutes(60) }),
    })
    await renderLoggedIn('t1')
    act(() => FakeWebSocket.latest().open())

    act(() => FakeWebSocket.latest().serverClose(UNAUTHORIZED_CLOSE))
    expect(badge()).toBe('Offline, refreshing every 30 s')
    await act(() => vi.advanceTimersByTimeAsync(LONGEST_RETRY_MS * 3))
    expect(FakeWebSocket.instances).toHaveLength(1)

    fireEvent.click(screen.getByRole('button', { name: 'Log out' }))
    await screen.findByRole('heading', { name: 'Log in' })
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'admin' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'pw' } })
    fireEvent.click(screen.getByRole('button', { name: 'Log in' }))
    await screen.findByRole('heading', { name: 'Monitors' })

    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2))
    expect(badge()).toBe('Connecting...')
    act(() => FakeWebSocket.latest().open())
    expect(authOf(FakeWebSocket.latest())).toEqual([{ type: 'auth', token: 't2' }])
    act(() => FakeWebSocket.latest().receive({ type: 'ready' }))
    expect(badge()).toBe('Live')
  })

  it('closes the connection on logout and a planned reconnect never happens', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    dashboardApi()
    await renderLoggedIn()
    const first = FakeWebSocket.latest()
    act(() => first.accept())

    act(() => first.serverClose(1006))
    fireEvent.click(screen.getByRole('button', { name: 'Log out' }))
    await screen.findByRole('heading', { name: 'Log in' })
    await act(() => vi.advanceTimersByTimeAsync(LONGEST_RETRY_MS * 3))

    expect(FakeWebSocket.instances).toHaveLength(1)
  })

  it('closes an open connection on logout', async () => {
    dashboardApi()
    await renderLoggedIn()
    const socket = FakeWebSocket.latest()
    act(() => socket.accept())

    fireEvent.click(screen.getByRole('button', { name: 'Log out' }))
    await screen.findByRole('heading', { name: 'Log in' })

    expect(socket.closedWith).toBe(1000)
    expect(FakeWebSocket.instances).toHaveLength(1)
  })

  it('ignores messages it does not understand', async () => {
    dashboardApi()
    await renderLoggedIn()
    const socket = FakeWebSocket.latest()
    act(() => socket.accept())

    act(() => {
      socket.receive('not json')
      socket.receive('[1, 2]')
      socket.receive({ type: 'something.new', monitorId: 1 })
      socket.receive({ type: 'check.result', monitorId: 'one' })
    })

    expect(badge()).toBe('Live')
  })
})

function guestApi(publicRead: boolean, extra: Record<string, () => Response> = {}) {
  return mockApi({
    'GET /api/public/settings': () => Response.json({ publicRead, contact: { email: null, linkedin: null } }),
    'GET /api/monitors': () => Response.json([]),
    ...extra,
  })
}

async function renderAsGuest() {
  render(
    <MemoryRouter initialEntries={['/']}>
      <App />
    </MemoryRouter>,
  )
  await screen.findByText('Viewing read only')
  await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1))
}

describe('live connection as a guest', () => {
  it('asks to watch as a guest and shows when it is live', async () => {
    guestApi(true)
    await renderAsGuest()

    const socket = FakeWebSocket.latest()
    act(() => socket.open())
    expect(authOf(socket)).toEqual([{ type: 'guest' }])
    act(() => socket.receive({ type: 'ready' }))
    expect(badge()).toBe('Live')
  })

  it('never connects while public read is off', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    guestApi(false)
    render(
      <MemoryRouter initialEntries={['/']}>
        <App />
      </MemoryRouter>,
    )
    await screen.findByRole('heading', { name: 'Log in' })
    await act(() => vi.advanceTimersByTimeAsync(LONGEST_RETRY_MS))

    expect(FakeWebSocket.instances).toHaveLength(0)
  })

  it('waits about a minute when all guest slots are taken and says so', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    guestApi(true)
    await renderAsGuest()
    act(() => FakeWebSocket.latest().open())

    act(() => FakeWebSocket.latest().serverClose(TOO_MANY_GUESTS_CLOSE))
    expect(badge()).toBe('Live updates busy, refreshing every 30 s')
    await act(() => vi.advanceTimersByTimeAsync(47_000))
    expect(FakeWebSocket.instances).toHaveLength(1)
    await act(() => vi.advanceTimersByTimeAsync(26_000))
    expect(FakeWebSocket.instances).toHaveLength(2)

    act(() => FakeWebSocket.latest().accept())
    expect(authOf(FakeWebSocket.latest())).toEqual([{ type: 'guest' }])
    expect(badge()).toBe('Live')
  })

  it('reconnects quietly when the guest time limit ends the connection', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    guestApi(true)
    await renderAsGuest()
    act(() => FakeWebSocket.latest().accept())

    act(() => FakeWebSocket.latest().serverClose(GUEST_TIME_LIMIT_CLOSE))
    expect(badge()).toBe('Live')
    await act(() => vi.advanceTimersByTimeAsync(1_210))
    expect(FakeWebSocket.instances).toHaveLength(2)

    act(() => FakeWebSocket.latest().accept())
    expect(authOf(FakeWebSocket.latest())).toEqual([{ type: 'guest' }])
    expect(badge()).toBe('Live')
  })

  it('stops when the backend refuses guests', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    guestApi(true)
    await renderAsGuest()
    act(() => FakeWebSocket.latest().open())

    act(() => FakeWebSocket.latest().serverClose(UNAUTHORIZED_CLOSE))
    expect(badge()).toBe('Offline, refreshing every 30 s')
    await act(() => vi.advanceTimersByTimeAsync(LONGEST_RETRY_MS * 3))
    expect(FakeWebSocket.instances).toHaveLength(1)
  })

  it('swaps the guest connection for a signed in one when you log in', async () => {
    guestApi(true, {
      'POST /api/auth/login': () => Response.json({ token: 't9', tokenType: 'Bearer', expiresAt: inMinutes(60) }),
      'GET /api/auth/me': () => Response.json(admin),
    })
    await renderAsGuest()
    const guest = FakeWebSocket.latest()
    act(() => guest.accept())

    fireEvent.click(screen.getByRole('link', { name: 'Log in' }))
    await screen.findByRole('heading', { name: 'Log in' })
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'admin' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'pw' } })
    fireEvent.click(screen.getByRole('button', { name: 'Log in' }))
    await screen.findByRole('heading', { name: 'Monitors' })

    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2))
    expect(guest.closedWith).toBe(1000)
    act(() => FakeWebSocket.latest().open())
    expect(authOf(FakeWebSocket.latest())).toEqual([{ type: 'auth', token: 't9' }])
  })
})

describe('busy retry delay', () => {
  it('is about a minute, varying by up to 20% either way', () => {
    expect(busyRetryDelay(() => 0)).toBe(48_000)
    expect(busyRetryDelay(() => 0.5)).toBe(60_000)
    expect(busyRetryDelay(() => 0.999_999)).toBe(72_000)
  })
})

describe('reconnect delay', () => {
  it('doubles from 1 s up to 30 s', () => {
    const middle = () => 0.5
    expect([0, 1, 2, 3, 4, 5, 6, 10].map((attempt) => reconnectDelay(attempt, middle))).toEqual([
      1_000, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000, 30_000,
    ])
  })

  it('varies by up to 20% either way', () => {
    expect(reconnectDelay(0, () => 0)).toBe(800)
    expect(reconnectDelay(0, () => 0.999_999)).toBe(1_200)
    expect(reconnectDelay(20, () => 0.999_999)).toBe(36_000)
  })
})
