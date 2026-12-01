import { vi } from 'vitest'

type Handler = (init?: RequestInit) => Response | Promise<Response>

// The monitor list and detail pages also load incidents next to their main data. Tests that
// don't care about incidents get an empty list for exactly these two requests; tests that do
// pass their own route, which wins.
const BACKGROUND_INCIDENTS = [/^GET \/api\/incidents\?status=open&limit=500$/, /^GET \/api\/monitors\/\d+\/incidents\?limit=10$/]

// Replaces fetch with fake answers keyed by "METHOD /path". Any other request fails the test.
export function mockApi(routes: Record<string, Handler>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input.toString()
    const key = `${init?.method ?? 'GET'} ${url}`
    const handler = routes[key]
    if (!handler) {
      if (BACKGROUND_INCIDENTS.some((pattern) => pattern.test(key))) {
        return Response.json([])
      }
      throw new Error(`Unexpected request: ${key}`)
    }
    return handler(init)
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

// Holds a fake response until the test opens it. The gate exists before the request does,
// so opening it works whether the page has sent its request yet or not.
export function gate() {
  let open: () => void = () => {}
  const opened = new Promise<void>((resolve) => {
    open = resolve
  })
  return { open: () => open(), wait: () => opened }
}

export function inMinutes(minutes: number): string {
  return new Date(Date.now() + minutes * 60_000).toISOString()
}

export function saveSession(token: string, expiresAt: string) {
  sessionStorage.setItem('pulsevigil.session', JSON.stringify({ token, expiresAt }))
}

export function authHeader(init?: RequestInit): string | null {
  return new Headers(init?.headers).get('Authorization')
}
