import { vi } from 'vitest'
import { PRIVATE_SETTINGS } from '../api/publicSettings.ts'
import type { AllUptime, MonitorUptime } from '../api/uptime.ts'
import { quorumPage } from './quorum.ts'

type Handler = (init?: RequestInit) => Response | Promise<Response>

const BACKGROUND: [RegExp, (match: RegExpExecArray) => unknown][] = [
  [/^GET \/api\/public\/settings$/, () => PRIVATE_SETTINGS],
  [/^GET \/api\/quorum\?after=0&limit=100$/, () => quorumPage([], { regions: ['local'] })],
  [/^GET \/api\/monitors\/\d+\/incidents\?limit=10$/, () => []],
  [/^GET \/api\/uptime\?window=24h$/, () => noUptimeList()],
  [/^GET \/api\/monitors\/(\d+)\/uptime$/, (match) => noUptime(Number(match[1]))],
]

const FROM = '2026-11-28T12:00:00Z'
const TO = '2026-11-29T12:00:00Z'

export function noUptimeList(): AllUptime {
  return { window: '24h', from: FROM, to: TO, maintenanceExclusion: 'EXACT', exactFrom: FROM, monitors: [] }
}

export function noUptime(monitorId: number): MonitorUptime {
  return {
    monitorId,
    windows: ['24h', '7d', '30d', '90d'].map((window) => ({
      window,
      from: FROM,
      to: TO,
      uptime: null,
      checks: 0,
      upChecks: 0,
      maintenanceExclusion: 'EXACT' as const,
      exactFrom: FROM,
    })),
    regions24h: [],
    slo: {
      target: 99.9,
      window: '30d',
      uptime: null,
      met: null,
      errorBudgetRemaining: null,
      allowedDowntimeMinutes: 43.2,
      usedDowntimeMinutes: null,
    },
  }
}

export function mockApi(routes: Record<string, Handler>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input.toString()
    const key = `${init?.method ?? 'GET'} ${url}`
    const handler = routes[key]
    if (!handler) {
      for (const [pattern, answer] of BACKGROUND) {
        const match = pattern.exec(key)
        if (match) return Response.json(answer(match))
      }
      throw new Error(`Unexpected request: ${key}`)
    }
    return handler(init)
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

export function apiCalls(fetchMock: ReturnType<typeof mockApi>) {
  return fetchMock.mock.calls.filter(([input]) => String(input) !== '/api/public/settings')
}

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
