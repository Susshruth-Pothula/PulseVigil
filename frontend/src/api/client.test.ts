import { afterEach, describe, expect, it, vi } from 'vitest'
import { authHeader, inMinutes, mockApi, saveSession } from '../test/mockApi.ts'
import { ApiError, apiFetch, isExpired, NetworkError, onUnauthorized, requestLogin, sessionStore } from './client.ts'

afterEach(() => onUnauthorized(null))

describe('apiFetch', () => {
  it('sends the saved token and returns the JSON body', async () => {
    saveSession('abc', inMinutes(30))
    const fetchMock = mockApi({ 'GET /api/monitors': () => Response.json([{ id: 1 }]) })

    const result = await apiFetch<{ id: number }[]>('/api/monitors')

    expect(result).toEqual([{ id: 1 }])
    expect(authHeader(fetchMock.mock.calls[0][1])).toBe('Bearer abc')
  })

  it('ends the session when a request with a token gets 401', async () => {
    saveSession('old-token', inMinutes(30))
    mockApi({ 'GET /api/monitors': () => new Response(null, { status: 401 }) })
    const handler = vi.fn()
    onUnauthorized(handler)

    await expect(apiFetch('/api/monitors')).rejects.toMatchObject({ status: 401 })

    expect(handler).toHaveBeenCalledOnce()
    expect(sessionStore.get()).toBeNull()
  })

  it('does not call the expiry handler for a 401 without a token', async () => {
    mockApi({ 'GET /api/monitors': () => new Response(null, { status: 401 }) })
    const handler = vi.fn()
    onUnauthorized(handler)

    await expect(apiFetch('/api/monitors')).rejects.toBeInstanceOf(ApiError)

    expect(handler).not.toHaveBeenCalled()
  })

  it('uses the detail message from the error body', async () => {
    saveSession('abc', inMinutes(30))
    mockApi({ 'GET /api/monitors/9': () => Response.json({ detail: 'Monitor 9 not found' }, { status: 404 }) })

    await expect(apiFetch('/api/monitors/9')).rejects.toMatchObject({ status: 404, message: 'Monitor 9 not found' })
  })

  it('keeps per-field messages from a validation error', async () => {
    saveSession('abc', inMinutes(30))
    mockApi({
      'POST /api/monitors': () =>
        Response.json(
          { detail: 'Request validation failed', errors: { name: 'must not be blank', target: 'size must be at most 2048' } },
          { status: 400 },
        ),
    })

    const error = await apiFetch('/api/monitors', { method: 'POST', body: '{}' }).catch((e: unknown) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 400,
      message: 'Request validation failed',
      fieldErrors: { name: 'must not be blank', target: 'size must be at most 2048' },
    })
  })

  it('still handles 403 and 500 without field errors', async () => {
    saveSession('abc', inMinutes(30))
    const handler = vi.fn()
    onUnauthorized(handler)
    mockApi({
      'POST /api/monitors': () => new Response(null, { status: 403 }),
      'GET /api/monitors': () => Response.json({ detail: 'Database is down' }, { status: 500 }),
    })

    await expect(apiFetch('/api/monitors', { method: 'POST', body: '{}' })).rejects.toMatchObject({
      status: 403,
      message: 'Request failed (403)',
      fieldErrors: {},
    })
    await expect(apiFetch('/api/monitors')).rejects.toMatchObject({ status: 500, message: 'Database is down' })
    // neither of these ends the session
    expect(handler).not.toHaveBeenCalled()
    expect(sessionStore.get()?.token).toBe('abc')
  })

  it('turns a failed request into a NetworkError', async () => {
    mockApi({
      'GET /api/monitors': () => {
        throw new TypeError('Failed to fetch')
      },
    })

    await expect(apiFetch('/api/monitors')).rejects.toBeInstanceOf(NetworkError)
  })
})

describe('requestLogin', () => {
  it('returns the token and its expiry', async () => {
    const expiresAt = inMinutes(60)
    mockApi({ 'POST /api/auth/login': () => Response.json({ token: 't1', tokenType: 'Bearer', expiresAt }) })

    await expect(requestLogin('admin', 'pw')).resolves.toEqual({ token: 't1', expiresAt })
  })

  it('treats 401 as wrong credentials, not an expired session', async () => {
    saveSession('still-here', inMinutes(30))
    mockApi({
      'POST /api/auth/login': () => Response.json({ detail: 'Invalid username or password' }, { status: 401 }),
    })
    const handler = vi.fn()
    onUnauthorized(handler)

    await expect(requestLogin('admin', 'wrong')).rejects.toMatchObject({
      status: 401,
      message: 'Invalid username or password',
    })
    expect(handler).not.toHaveBeenCalled()
    expect(sessionStore.get()?.token).toBe('still-here')
  })
})

describe('isExpired', () => {
  it('compares the expiry time with now', () => {
    const now = Date.parse('2026-11-28T12:00:00Z')

    expect(isExpired({ token: 't', expiresAt: '2026-11-28T12:30:00Z' }, now)).toBe(false)
    expect(isExpired({ token: 't', expiresAt: '2026-11-28T11:59:59Z' }, now)).toBe(true)
    expect(isExpired({ token: 't', expiresAt: 'not a date' }, now)).toBe(true)
  })
})
