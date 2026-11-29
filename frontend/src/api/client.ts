// Small fetch wrapper for the PulseVigil API: keeps the login token, sends it with every
// request and turns error responses into ApiError.

export type Session = { token: string; expiresAt: string }
export type CurrentUser = { username: string; roles: string[] }
type LoginResponse = { token: string; tokenType: string; expiresAt: string }

export class ApiError extends Error {
  readonly status: number
  // per-field messages from a 400 validation error, e.g. { name: "must not be blank" }
  readonly fieldErrors: Record<string, string>

  constructor(status: number, message: string, fieldErrors: Record<string, string> = {}) {
    super(message)
    this.status = status
    this.fieldErrors = fieldErrors
  }
}

// fetch itself failed, so the request never got an answer (server down, no network)
export class NetworkError extends Error {
  constructor() {
    super("Can't reach the server. Try again.")
  }
}

const SESSION_KEY = 'pulsevigil.session'

// sessionStorage keeps you logged in across a refresh but is cleared when the tab closes.
// Storage can throw (private mode, blocked storage), so every access is guarded.
export const sessionStore = {
  get(): Session | null {
    try {
      const raw = sessionStorage.getItem(SESSION_KEY)
      return raw ? (JSON.parse(raw) as Session) : null
    } catch {
      return null
    }
  },
  set(session: Session) {
    try {
      sessionStorage.setItem(SESSION_KEY, JSON.stringify(session))
    } catch {
      // without storage the login only lasts until the next refresh
    }
  },
  clear() {
    try {
      sessionStorage.removeItem(SESSION_KEY)
    } catch {
      // nothing to clear
    }
  },
}

export function isExpired(session: Session, now = Date.now()): boolean {
  const expiresAt = Date.parse(session.expiresAt)
  return Number.isNaN(expiresAt) || expiresAt <= now
}

// Called when a request made with a token comes back 401 (expired or no longer valid).
let unauthorizedHandler: (() => void) | null = null

export function onUnauthorized(handler: (() => void) | null) {
  unauthorizedHandler = handler
}

async function send(path: string, init: RequestInit): Promise<Response> {
  try {
    return await fetch(path, init)
  } catch (error) {
    // a request we cancelled on purpose isn't a network problem
    if (init.signal?.aborted) {
      throw error
    }
    throw new NetworkError()
  }
}

export function isAbortError(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError'
}

async function errorFrom(response: Response): Promise<ApiError> {
  // the backend sends ProblemDetail JSON with a "detail" message for most errors,
  // and validation errors add an "errors" object with one message per field
  const body = (await response.json().catch(() => null)) as { detail?: string; errors?: unknown } | null
  const fieldErrors: Record<string, string> = {}
  if (body?.errors && typeof body.errors === 'object') {
    for (const [field, message] of Object.entries(body.errors)) {
      if (typeof message === 'string') fieldErrors[field] = message
    }
  }
  return new ApiError(response.status, body?.detail ?? `Request failed (${response.status})`, fieldErrors)
}

export async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const session = sessionStore.get()
  const headers = new Headers(init.headers)
  headers.set('Accept', 'application/json')
  if (init.body) {
    headers.set('Content-Type', 'application/json')
  }
  if (session) {
    headers.set('Authorization', `Bearer ${session.token}`)
  }

  const response = await send(path, { ...init, headers })

  if (response.status === 401 && session) {
    sessionStore.clear()
    unauthorizedHandler?.()
    throw new ApiError(401, 'Your session expired. Log in again.')
  }
  if (!response.ok) {
    throw await errorFrom(response)
  }
  if (response.status === 204) {
    return undefined as T
  }
  return (await response.json()) as T
}

// Login is separate from apiFetch: a 401 here means wrong credentials, not an expired session.
export async function requestLogin(username: string, password: string): Promise<Session> {
  const response = await send('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify({ username, password }),
  })
  if (!response.ok) {
    throw await errorFrom(response)
  }
  const body = (await response.json()) as LoginResponse
  return { token: body.token, expiresAt: body.expiresAt }
}

// Uses the given token directly, so a failure here never triggers the "session expired" handler.
export async function fetchCurrentUser(token: string): Promise<CurrentUser> {
  const response = await send('/api/auth/me', {
    headers: { Accept: 'application/json', Authorization: `Bearer ${token}` },
  })
  if (!response.ok) {
    throw await errorFrom(response)
  }
  return (await response.json()) as CurrentUser
}
